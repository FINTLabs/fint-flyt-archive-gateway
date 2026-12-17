package no.novari.flyt.archive.gateway.resource

import io.github.oshai.kotlinlogging.KotlinLogging
import no.novari.flyt.archive.gateway.links.NoSuchLinkException
import no.novari.flyt.archive.gateway.resource.configuration.ResourcePipeline
import no.novari.flyt.archive.gateway.resource.configuration.ResourcePublishingConfigurationProperties
import no.novari.flyt.archive.gateway.resource.web.FintArchiveResourceClient
import no.novari.kafka.starter.producer.send
import no.novari.kafka.starter.topic.EntityCleanupFrequency
import no.novari.kafka.starter.topic.EntityTopicConfig
import no.novari.kafka.starter.topic.KafkaTopics
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.kafka.core.KafkaAdmin
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.scheduling.annotation.SchedulingConfigurer
import org.springframework.scheduling.config.CronTask
import org.springframework.scheduling.config.IntervalTask
import org.springframework.scheduling.config.ScheduledTaskRegistrar
import org.springframework.scheduling.support.CronTrigger
import org.springframework.web.client.RestClientException
import java.time.Duration
import java.time.LocalTime
import java.util.Random
import java.util.concurrent.ConcurrentHashMap

@Configuration
class FintResourcePublishingConfiguration(
    @Value("\${fint.org-id}") orgId: String,
    @Value("\${fint.application-id}") applicationId: String,
    private val resourcePublishingConfigurationProperties: ResourcePublishingConfigurationProperties,
    resourcePipelines: List<ResourcePipeline<*>>,
    private val kafkaTemplate: KafkaTemplate<String, Any>,
    private val fintArchiveResourceClient: FintArchiveResourceClient,
) : SchedulingConfigurer {
    private val randomSeededByOrgAndApplicationId = Random(31L * orgId.hashCode() + applicationId.hashCode())

    @Suppress("UNCHECKED_CAST")
    private val resourcePipelines: List<ResourcePipeline<Any>> = resourcePipelines.map { it as ResourcePipeline<Any> }
    private val lastUpdatedTimestampForPulledResourcesPerResourcePath =
        ConcurrentHashMap<String, Long>(resourcePipelines.size)

    @Bean
    fun resourceTopicCreation(topics: KafkaTopics): KafkaAdmin.NewTopics {
        val resourceTopicRetentionTime =
            Duration
                .ofDays(1)
                .plus(requireNotNull(resourcePublishingConfigurationProperties.reset?.resourceTopicRetentionTimeOffset))
        val config =
            EntityTopicConfig(
                nullValueRetention = resourceTopicRetentionTime,
                // Keeps cleanup policy delete,compact, as lastValueRetentionTime did in fint-kafka 6.
                lastValueRetention = resourceTopicRetentionTime,
                cleanupFrequency = EntityCleanupFrequency.NORMAL,
                partitions = 1,
            )
        return KafkaAdmin.NewTopics(
            *resourcePipelines
                .mapNotNull {
                    it.kafkaProperties?.let { kafkaProperties ->
                        topics.newTopic(kafkaProperties.topic, config)
                    }
                }.toTypedArray(),
        )
    }

    override fun configureTasks(taskRegistrar: ScheduledTaskRegistrar) {
        val timeOfDayToReset = getTimeOfDayToReset()
        val cronTrigger = createCronTrigger(timeOfDayToReset)
        taskRegistrar.addCronTask(
            CronTask(
                {
                    lastUpdatedTimestampForPulledResourcesPerResourcePath.clear()
                    log.info { "Reset last updated timestamp" }
                },
                cronTrigger,
            ),
        )
        log.atInfo {
            message = "Scheduled reset of last updated timestamp at {}"
            arguments = arrayOf(timeOfDayToReset)
        }

        taskRegistrar.addFixedDelayTask(
            IntervalTask(
                this::pullAllUpdatedResources,
                requireNotNull(resourcePublishingConfigurationProperties.pull?.fixedDelay),
                requireNotNull(resourcePublishingConfigurationProperties.pull?.initialDelay),
            ),
        )
    }

    private fun createCronTrigger(localTime: LocalTime): CronTrigger =
        CronTrigger("${localTime.second} ${localTime.minute} ${localTime.hour} * * ?")

    private fun getTimeOfDayToReset(): LocalTime {
        val from = requireNotNull(resourcePublishingConfigurationProperties.reset?.fromTimeOfDay)
        val to = requireNotNull(resourcePublishingConfigurationProperties.reset?.toTimeOfDay)
        if (from == to) {
            return from
        }

        val duration =
            if (from.isBefore(to)) {
                Duration.between(from, to)
            } else {
                Duration.between(from, to).plusHours(24)
            }

        return from.plusSeconds(randomSeededByOrgAndApplicationId.nextLong(1, duration.seconds))
    }

    private fun pullAllUpdatedResources() {
        log.info { "Starting pulling resources" }
        resourcePipelines.forEach(::pullUpdatedResources)
        log.info { "Completed pulling resources" }
    }

    private fun pullUpdatedResources(resourcePipeline: ResourcePipeline<Any>) {
        val resourceUrl = resourcePipeline.urlResourcePath
        try {
            val updatedResources = getUpdatedResources(resourceUrl, resourcePipeline.resourceClass)
            if (updatedResources.isEmpty()) {
                return
            }

            // The timestamp has already moved on, so one resource without a key must not stop the rest.
            val handled = updatedResources.count { resource -> handleResource(resource, resourcePipeline) }
            val skipped = updatedResources.size - handled
            if (skipped > 0) {
                log.atWarn {
                    message = "Skipped {} entities without self link from {}"
                    arguments = arrayOf(skipped, resourceUrl)
                }
            }
            resourcePipeline.cacheProperties?.let { cacheProperties ->
                log.atInfo {
                    message = "{} entities cached in {}"
                    arguments = arrayOf(handled, cacheProperties.cache.alias)
                }
            }
            resourcePipeline.kafkaProperties?.let { kafkaProperties ->
                log.atInfo {
                    message = "{} entities sent to {}"
                    arguments = arrayOf(handled, kafkaProperties.topic.name)
                }
            }
        } catch (error: Exception) {
            log.atError {
                message = "An error occurred processing entities"
                cause = error
            }
        }
    }

    /** Returns false, and writes nothing, when the resource has no key: no cache key or no Kafka key. */
    private fun handleResource(
        resource: Any,
        resourcePipeline: ResourcePipeline<Any>,
    ): Boolean {
        val cacheKeys = resourcePipeline.cacheProperties?.createKeys?.apply(resource)
        val kafkaKey =
            try {
                resourcePipeline.kafkaProperties?.createKafkaKey?.apply(resource)
            } catch (_: NoSuchLinkException) {
                return false
            }
        if (cacheKeys?.isEmpty() == true) {
            return false
        }

        resourcePipeline.cacheProperties?.let { cacheProperties ->
            cacheProperties.cache.put(requireNotNull(cacheKeys), resource)
        }
        resourcePipeline.kafkaProperties?.let { kafkaProperties ->
            kafkaTemplate.send(kafkaProperties.topic, requireNotNull(kafkaKey), resource)
        }
        return true
    }

    private fun getUpdatedResources(
        urlResourcePath: String,
        resourceClass: Class<Any>,
    ): List<Any> =
        try {
            val lastUpdatedTimestampFromServer = fintArchiveResourceClient.getLastUpdated(urlResourcePath)
            if (lastUpdatedTimestampFromServer == null) {
                log.atWarn {
                    message = "Last-updated response was null for {}"
                    arguments = arrayOf(urlResourcePath)
                }
                return emptyList()
            }

            val lastUpdatedTimestampForPulledResources =
                lastUpdatedTimestampForPulledResourcesPerResourcePath.getOrDefault(urlResourcePath, 0L)
            if (lastUpdatedTimestampFromServer == lastUpdatedTimestampForPulledResources) {
                return emptyList()
            }

            val resources =
                fintArchiveResourceClient
                    .getResourcesSince(urlResourcePath, resourceClass, lastUpdatedTimestampForPulledResources)

            lastUpdatedTimestampForPulledResourcesPerResourcePath[urlResourcePath] = lastUpdatedTimestampFromServer
            resources
        } catch (error: RestClientException) {
            log.atError {
                message = "Could not pull entities from url resource path={}"
                arguments = arrayOf(urlResourcePath)
                cause = error
            }
            emptyList()
        }

    companion object {
        private val log = KotlinLogging.logger {}
    }
}
