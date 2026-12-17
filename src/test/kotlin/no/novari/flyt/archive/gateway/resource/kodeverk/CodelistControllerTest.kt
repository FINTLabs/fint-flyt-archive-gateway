package no.novari.flyt.archive.gateway.resource.kodeverk

import no.novari.fint.model.felles.kompleksedatatyper.Identifikator
import no.novari.fint.model.resource.Link
import no.novari.fint.model.resource.arkiv.noark.ArkivressursResource
import no.novari.fint.model.resource.arkiv.noark.KlasseResource
import no.novari.fint.model.resource.arkiv.noark.KlassifikasjonssystemResource
import no.novari.flyt.cache.FlytCache
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.json.JsonMapper

@ExtendWith(MockitoExtension::class)
class CodelistControllerTest {
    private lateinit var arkivressursResourceCache: FlytCache<String, ArkivressursResource>
    private lateinit var klassifikasjonssystemResourceCache: FlytCache<String, KlassifikasjonssystemResource>
    private lateinit var arkivressursDisplayNameMapper: ArkivressursDisplayNameMapper
    private lateinit var codelistController: CodelistController

    @BeforeEach
    fun setUp() {
        arkivressursResourceCache = mock()
        klassifikasjonssystemResourceCache = mock()
        arkivressursDisplayNameMapper = mock()
        codelistController =
            CodelistController(
                mock(),
                mock(),
                arkivressursResourceCache,
                mock(),
                mock(),
                mock(),
                klassifikasjonssystemResourceCache,
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                arkivressursDisplayNameMapper,
            )
    }

    @Test
    fun `getArkivressurs returns split display name fields`() {
        val arkivressurs =
            arkivressurs(
                selfLink = "https://beta.felleskomponent.no/arkiv/noark/arkivressurs/systemid/18693",
                systemId = "18693",
            )
        whenever(arkivressursResourceCache.distinctValues()).thenReturn(listOf(arkivressurs))
        whenever(arkivressursDisplayNameMapper.findPersonalressursBrukernavn(arkivressurs))
            .thenReturn("EGIBAL")
        whenever(arkivressursDisplayNameMapper.findPersonNavn(arkivressurs))
            .thenReturn("Egil Ballestad")

        val response = codelistController.getArkivressurs()

        assertThat(response.body)
            .containsExactly(
                ResourceReference(
                    id = "https://beta.felleskomponent.no/arkiv/noark/arkivressurs/systemid/18693",
                    displayName = "[EGIBAL] Egil Ballestad #18693",
                    functionalId = "EGIBAL",
                    name = "Egil Ballestad",
                    technicalId = "18693",
                ),
            )
    }

    @Test
    fun `getArkivressurs returns empty split display name fields when no resource match is found`() {
        val arkivressurs =
            arkivressurs(
                selfLink = "https://beta.felleskomponent.no/arkiv/noark/arkivressurs/systemid/18699",
                systemId = "18699",
            )
        whenever(arkivressursResourceCache.distinctValues()).thenReturn(listOf(arkivressurs))
        whenever(arkivressursDisplayNameMapper.findPersonalressursBrukernavn(arkivressurs))
            .thenReturn(null)
        whenever(arkivressursDisplayNameMapper.findPersonNavn(arkivressurs))
            .thenReturn(null)

        val response = codelistController.getArkivressurs()

        assertThat(response.body)
            .containsExactly(
                ResourceReference(
                    id = "https://beta.felleskomponent.no/arkiv/noark/arkivressurs/systemid/18699",
                    displayName = "#18699",
                    functionalId = "",
                    name = "",
                    technicalId = "18699",
                ),
            )
    }

    // Real FINT model objects: without a self relation, getSelfLinks() returns null.
    @Test
    fun `getArkivressurs skips arkivressurs without self link`() {
        whenever(arkivressursResourceCache.distinctValues()).thenReturn(
            listOf(
                """{"_links":{"self":[{"href":"https://example.com/arkivressurs/1"}]}}""",
                """{}""",
                """{"_links":{"self":[null]}}""",
                """{"_links":{"self":[{}]}}""",
                """{"_links":{"self":[{"href":""}]}}""",
                """{"_links":{"self":[null,{"href":"https://example.com/arkivressurs/2"}]}}""",
            ).map { JsonMapper().readValue(it, ArkivressursResource::class.java) },
        )

        val response = codelistController.getArkivressurs()

        assertThat(response.body!!.map(ResourceReference::id))
            .containsExactly("https://example.com/arkivressurs/1", "https://example.com/arkivressurs/2")
    }

    @Test
    fun `getKlassifikasjonssystem skips klassifikasjonssystem without self link`() {
        whenever(klassifikasjonssystemResourceCache.distinctValues()).thenReturn(
            listOf(
                KlassifikasjonssystemResource(),
                KlassifikasjonssystemResource().apply { addSelf(Link.with("https://example.com/system/1")) },
            ),
        )

        val response = codelistController.getKlassifikasjonssystem()

        assertThat(response.body!!.map(ResourceReference::id)).containsExactly("https://example.com/system/1")
    }

    @Test
    fun `getKlasse returns 404 when klassifikasjonssystem is unknown`() {
        whenever(klassifikasjonssystemResourceCache.getOrNull("unknown")).thenReturn(null)

        assertThatThrownBy { codelistController.getKlasse("unknown") }
            .isInstanceOfSatisfying(ResponseStatusException::class.java) { exception ->
                assertThat(exception.statusCode).isEqualTo(HttpStatus.NOT_FOUND)
                assertThat(exception.reason).isEqualTo("Klassifikasjonssystem not found")
            }
    }

    @Test
    fun `getKlasse returns an empty list when klassifikasjonssystem has no klasser`() {
        whenever(klassifikasjonssystemResourceCache.getOrNull("known")).thenReturn(KlassifikasjonssystemResource())

        val response = codelistController.getKlasse("known")

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.body).isEmpty()
    }

    @Test
    fun `getKlasse skips klasser without klasseId`() {
        val klassifikasjonssystem =
            JsonMapper().readValue(
                """{"klasse":[null,{},{"klasseId":null},{"klasseId":" "},{"klasseId":"123","tittel":"Klasse"}]}""",
                KlassifikasjonssystemResource::class.java,
            )
        whenever(klassifikasjonssystemResourceCache.getOrNull("known")).thenReturn(klassifikasjonssystem)

        val response = codelistController.getKlasse("known")

        assertThat(response.body).containsExactly(ResourceReference("123", "[123] Klasse"))
    }

    @Test
    fun `getKlasse returns klasser in klassifikasjonssystem`() {
        val klassifikasjonssystem =
            KlassifikasjonssystemResource().apply {
                klasse =
                    listOf(
                        KlasseResource().apply {
                            klasseId = "123"
                            tittel = "Klasse"
                        },
                    )
            }
        whenever(klassifikasjonssystemResourceCache.getOrNull("known")).thenReturn(klassifikasjonssystem)

        val response = codelistController.getKlasse("known")

        assertThat(response.body).containsExactly(ResourceReference("123", "[123] Klasse"))
    }

    private fun arkivressurs(
        selfLink: String,
        systemId: String,
    ): ArkivressursResource {
        val arkivressurs: ArkivressursResource = mock()
        whenever(arkivressurs.selfLinks).thenReturn(listOf(Link.with(selfLink)))
        whenever(arkivressurs.systemId).thenReturn(
            Identifikator().apply {
                identifikatorverdi = systemId
            },
        )

        return arkivressurs
    }
}
