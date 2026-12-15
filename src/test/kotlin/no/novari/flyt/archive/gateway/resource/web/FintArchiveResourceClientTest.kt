package no.novari.flyt.archive.gateway.resource.web

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import no.novari.fint.model.resource.arkiv.kodeverk.PartRolleResource
import no.novari.flyt.archive.gateway.links.ResourceLinkUtil
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

class FintArchiveResourceClientTest {
    private val restClientBuilder = RestClient.builder().baseUrl("https://fint.example")
    private val server = MockRestServiceServer.bindTo(restClientBuilder).build()
    private val client =
        FintArchiveResourceClient(
            FintArchiveResourceClientProperties(),
            restClientBuilder.build(),
            SimpleMeterRegistry(),
            mock(),
            JsonMapper(),
        )

    @Test
    fun `getResourcesSince skips null entries`() {
        server
            .expect(requestTo("https://fint.example/arkiv/kodeverk/partrolle?sinceTimeStamp=0"))
            .andRespond(
                withSuccess(
                    """
                    {"_embedded":{"_entries":[
                      {"_links":{"self":[{"href":"https://example.com/partrolle/1"}]}},
                      null,
                      {"_links":{"self":[{"href":"https://example.com/partrolle/2"}]}}
                    ]}}
                    """.trimIndent(),
                    MediaType.APPLICATION_JSON,
                ),
            )

        val resources = client.getResourcesSince("arkiv/kodeverk/partrolle", PartRolleResource::class.java, 0L)

        assertThat(resources.map(ResourceLinkUtil::getFirstSelfLink))
            .containsExactly("https://example.com/partrolle/1", "https://example.com/partrolle/2")
        server.verify()
    }
}
