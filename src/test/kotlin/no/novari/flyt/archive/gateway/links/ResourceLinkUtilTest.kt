package no.novari.flyt.archive.gateway.links

import no.novari.fint.model.resource.arkiv.noark.ArkivressursResource
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.json.JsonMapper

// FINT model objects read from JSON, as FINT sends them: the model accepts all of these.
class ResourceLinkUtilTest {
    @ParameterizedTest
    @ValueSource(
        strings = [
            """{}""",
            """{"_links":{}}""",
            """{"_links":{"self":null}}""",
            """{"_links":{"self":[]}}""",
            """{"_links":{"self":[null]}}""",
            """{"_links":{"self":[{}]}}""",
            """{"_links":{"self":[{"href":null}]}}""",
            """{"_links":{"self":[{"href":""}]}}""",
            """{"_links":{"self":[{"href":" "}]}}""",
        ],
    )
    fun `a resource without a usable self link has no self links`(json: String) {
        val resource = arkivressurs(json)

        assertThat(ResourceLinkUtil.getSelfLinks(resource)).isEmpty()
        assertThatThrownBy { ResourceLinkUtil.getFirstSelfLink(resource) }
            .isInstanceOf(NoSuchLinkException::class.java)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{}""",
            """{"_links":{"personalressurs":null}}""",
            """{"_links":{"personalressurs":[null]}}""",
            """{"_links":{"personalressurs":[{}]}}""",
            """{"_links":{"personalressurs":[{"href":""}]}}""",
        ],
    )
    fun `a resource without a usable link has no first link`(json: String) {
        val resource = arkivressurs(json)

        assertThatThrownBy {
            ResourceLinkUtil.getFirstLink(resource::getPersonalressurs, resource, "Personalressurs")
        }.isInstanceOf(NoSuchLinkException::class.java)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"_links":{"self":[{"href":"https://example.com/1"},{"href":"https://example.com/2"}]}}""",
            """{"_links":{"self":[null,{"href":"https://example.com/1"},{"href":""},{"href":"https://example.com/2"}]}}""",
        ],
    )
    fun `returns the usable self links in order`(json: String) {
        val resource = arkivressurs(json)

        assertThat(
            ResourceLinkUtil.getSelfLinks(resource),
        ).containsExactly("https://example.com/1", "https://example.com/2")
        assertThat(ResourceLinkUtil.getFirstSelfLink(resource)).isEqualTo("https://example.com/1")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"_links":{"personalressurs":[{"href":"https://example.com/p/1"}]}}""",
            """{"_links":{"personalressurs":[null,{"href":""},{"href":"https://example.com/p/1"}]}}""",
        ],
    )
    fun `returns the first usable link`(json: String) {
        val resource = arkivressurs(json)

        assertThat(ResourceLinkUtil.getFirstLink(resource::getPersonalressurs, resource, "Personalressurs"))
            .isEqualTo("https://example.com/p/1")
    }

    private fun arkivressurs(json: String): ArkivressursResource =
        JsonMapper().readValue(json, ArkivressursResource::class.java)
}
