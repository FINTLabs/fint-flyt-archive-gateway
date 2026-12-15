package no.novari.flyt.archive.gateway.resource

import no.novari.fint.model.resource.arkiv.kodeverk.PartRolleResource
import no.novari.flyt.archive.gateway.resource.configuration.FintLinksResourcePipelineFactory
import no.novari.flyt.archive.gateway.resource.configuration.ResourcePublishingConfigurationProperties
import no.novari.flyt.archive.gateway.resource.configuration.ResourcePublishingPullConfigurationProperties
import no.novari.flyt.archive.gateway.resource.configuration.ResourcePublishingResetConfigurationProperties
import no.novari.flyt.archive.gateway.resource.web.FintArchiveResourceClient
import no.novari.flyt.cache.FlytCache
import no.novari.kafka.starter.topic.EntityTopicName
import no.novari.kafka.starter.topic.KafkaTopics
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.scheduling.config.ScheduledTaskRegistrar
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.LocalTime

/** The scheduled pull with the production pipeline (keys from the self links) and real FINT model objects. */
class FintResourcePublishingConfigurationTest {
    private val cache: FlytCache<String, PartRolleResource> = mock()
    private val kafkaTemplate: KafkaTemplate<String, Any> = mock()
    private val fintArchiveResourceClient: FintArchiveResourceClient = mock()
    private val topicName: EntityTopicName = mock { on { name } doReturn TOPIC }
    private val topics: KafkaTopics = mock { on { entity(any(), anyOrNull(), anyOrNull()) } doReturn topicName }

    @Test
    fun `a resource without self link is skipped and does not stop the rest`() {
        val first = partRolle("https://example.com/partrolle/1")
        val second = partRolle("https://example.com/partrolle/2")
        val third = partRolle("https://example.com/partrolle/3")
        // Every form of a missing self link that the model accepts from JSON, between valid resources.
        val withoutSelfLink =
            listOf(
                """{}""",
                """{"_links":{"self":null}}""",
                """{"_links":{"self":[null]}}""",
                """{"_links":{"self":[{}]}}""",
                """{"_links":{"self":[{"href":""}]}}""",
            ).map { jsonMapper.readValue(it, PartRolleResource::class.java) }
        givenFint(
            first,
            *withoutSelfLink.take(3).toTypedArray(),
            second,
            *withoutSelfLink.drop(3).toTypedArray(),
            third,
        )

        pull()

        for (resource in listOf(first, second, third)) {
            val selfLink = resource.selfLinks.single().href
            verify(cache).put(listOf(selfLink), resource)
            verify(kafkaTemplate).send(TOPIC, selfLink, resource)
        }
        verify(cache, times(3)).put(any<Collection<String>>(), any())
        verify(kafkaTemplate, times(3)).send(any<String>(), any<String>(), any())
    }

    private fun pull() {
        val pipeline =
            FintLinksResourcePipelineFactory(topics)
                .createResourcePipeLine(PartRolleResource::class.java, cache, PATH.split("/"), true)
        val configuration =
            FintResourcePublishingConfiguration(
                "org",
                "app",
                properties(),
                listOf(pipeline),
                kafkaTemplate,
                fintArchiveResourceClient,
            )
        val registrar = ScheduledTaskRegistrar()
        configuration.configureTasks(registrar)
        registrar.fixedDelayTaskList
            .single()
            .runnable
            .run()
    }

    @Suppress("UNCHECKED_CAST")
    private fun givenFint(vararg resources: PartRolleResource) {
        whenever(fintArchiveResourceClient.getLastUpdated(PATH)).thenReturn(1L)
        whenever(
            fintArchiveResourceClient.getResourcesSince(PATH, PartRolleResource::class.java as Class<Any>, 0L),
        ).thenReturn(resources.toList())
    }

    private fun partRolle(selfLink: String) =
        jsonMapper.readValue("""{"_links":{"self":[{"href":"$selfLink"}]}}""", PartRolleResource::class.java)

    private fun properties() =
        ResourcePublishingConfigurationProperties().apply {
            reset =
                ResourcePublishingResetConfigurationProperties().apply {
                    fromTimeOfDay = LocalTime.of(1, 0)
                    toTimeOfDay = LocalTime.of(1, 0)
                    resourceTopicRetentionTimeOffset = Duration.ofHours(1)
                }
            pull =
                ResourcePublishingPullConfigurationProperties().apply {
                    initialDelay = Duration.ofHours(1)
                    fixedDelay = Duration.ofHours(1)
                }
        }

    private companion object {
        const val PATH = "arkiv/kodeverk/partrolle"
        const val TOPIC = "partrolle-topic"
        val jsonMapper = JsonMapper()
    }
}
