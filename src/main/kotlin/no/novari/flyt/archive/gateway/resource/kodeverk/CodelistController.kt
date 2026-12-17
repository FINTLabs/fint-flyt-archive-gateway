package no.novari.flyt.archive.gateway.resource.kodeverk

import io.github.oshai.kotlinlogging.KotlinLogging
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import no.novari.fint.model.felles.basisklasser.Begrep
import no.novari.fint.model.felles.kompleksedatatyper.Identifikator
import no.novari.fint.model.resource.FintLinks
import no.novari.fint.model.resource.arkiv.kodeverk.DokumentStatusResource
import no.novari.fint.model.resource.arkiv.kodeverk.DokumentTypeResource
import no.novari.fint.model.resource.arkiv.kodeverk.FormatResource
import no.novari.fint.model.resource.arkiv.kodeverk.JournalStatusResource
import no.novari.fint.model.resource.arkiv.kodeverk.JournalpostTypeResource
import no.novari.fint.model.resource.arkiv.kodeverk.KorrespondansepartTypeResource
import no.novari.fint.model.resource.arkiv.kodeverk.PartRolleResource
import no.novari.fint.model.resource.arkiv.kodeverk.SaksmappetypeResource
import no.novari.fint.model.resource.arkiv.kodeverk.SaksstatusResource
import no.novari.fint.model.resource.arkiv.kodeverk.SkjermingshjemmelResource
import no.novari.fint.model.resource.arkiv.kodeverk.TilgangsgruppeResource
import no.novari.fint.model.resource.arkiv.kodeverk.TilgangsrestriksjonResource
import no.novari.fint.model.resource.arkiv.kodeverk.TilknyttetRegistreringSomResource
import no.novari.fint.model.resource.arkiv.kodeverk.VariantformatResource
import no.novari.fint.model.resource.arkiv.noark.AdministrativEnhetResource
import no.novari.fint.model.resource.arkiv.noark.ArkivdelResource
import no.novari.fint.model.resource.arkiv.noark.ArkivressursResource
import no.novari.fint.model.resource.arkiv.noark.KlasseResource
import no.novari.fint.model.resource.arkiv.noark.KlassifikasjonssystemResource
import no.novari.flyt.archive.gateway.links.ResourceLinkUtil
import no.novari.flyt.cache.FlytCache
import no.novari.flyt.security.UrlPaths.INTERNAL_API
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

@RestController
@RequestMapping("$INTERNAL_API/arkiv/kodeverk")
@Tag(name = "Kodeverk", description = "Cachede arkivkodeverk og arkivressurser.")
class CodelistController(
    private val administrativEnhetResourceCache: FlytCache<String, AdministrativEnhetResource>,
    private val arkivdelResourceCache: FlytCache<String, ArkivdelResource>,
    private val arkivressursResourceCache: FlytCache<String, ArkivressursResource>,
    private val tilknyttetRegistreringSomResourceCache: FlytCache<String, TilknyttetRegistreringSomResource>,
    private val dokumentStatusResourceCache: FlytCache<String, DokumentStatusResource>,
    private val dokumentTypeResourceCache: FlytCache<String, DokumentTypeResource>,
    private val klassifikasjonssystemResourceCache: FlytCache<String, KlassifikasjonssystemResource>,
    private val partRolleResourceCache: FlytCache<String, PartRolleResource>,
    private val korrespondansepartTypeResourceCache: FlytCache<String, KorrespondansepartTypeResource>,
    private val saksstatusResourceCache: FlytCache<String, SaksstatusResource>,
    private val skjermingshjemmelResourceCache: FlytCache<String, SkjermingshjemmelResource>,
    private val tilgangsrestriksjonResourceCache: FlytCache<String, TilgangsrestriksjonResource>,
    private val journalStatusResourceCache: FlytCache<String, JournalStatusResource>,
    private val journalpostTypeResourceCache: FlytCache<String, JournalpostTypeResource>,
    private val saksmappetypeResourceCache: FlytCache<String, SaksmappetypeResource>,
    private val variantformatResourceCache: FlytCache<String, VariantformatResource>,
    private val formatResourceCache: FlytCache<String, FormatResource>,
    private val tilgangsgruppeResourceCache: FlytCache<String, TilgangsgruppeResource>,
    private val arkivressursDisplayNameMapper: ArkivressursDisplayNameMapper,
) {
    @GetMapping("administrativenhet")
    @Operation(summary = "List administrative enheter")
    fun getAdministrativEnheter(): ResponseEntity<Collection<ResourceReference>> =
        ResponseEntity.ok(
            administrativEnhetResourceCache
                .distinctValues()
                .mapWithSelfLink { administrativEnhetResource, selfLink ->
                    ResourceReference(
                        selfLink,
                        ResourceReferenceDisplayNameBuilder()
                            .technicalId(administrativEnhetResource.systemId)
                            .name(administrativEnhetResource.navn)
                            .build(),
                    )
                },
        )

    @GetMapping("klassifikasjonssystem")
    @Operation(summary = "List klassifikasjonssystemer")
    fun getKlassifikasjonssystem(): ResponseEntity<Collection<ResourceReference>> =
        ResponseEntity.ok(
            klassifikasjonssystemResourceCache
                .distinctValues()
                .mapWithSelfLink { klassifikasjonssystemResource, selfLink ->
                    ResourceReference(
                        selfLink,
                        ResourceReferenceDisplayNameBuilder()
                            .technicalId(klassifikasjonssystemResource.systemId)
                            .name(klassifikasjonssystemResource.tittel)
                            .build(),
                    )
                },
        )

    @GetMapping("klasse")
    @Operation(
        summary = "List klasser for klassifikasjonssystem",
        description = "Returnerer klasser som hører til et gitt klassifikasjonssystem.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "Klassene i klassifikasjonssystemet, eventuelt ingen."),
            ApiResponse(
                responseCode = "404",
                description = "Fant ikke klassifikasjonssystemet.",
                content = [
                    Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = Schema(implementation = ProblemDetail::class),
                    ),
                ],
            ),
        ],
    )
    fun getKlasse(
        @Parameter(description = "Self-link for klassifikasjonssystemet.", required = true)
        @RequestParam klassifikasjonssystemLink: String,
    ): ResponseEntity<Collection<ResourceReference>> {
        val klassifikasjonssystem =
            klassifikasjonssystemResourceCache.getOrNull(klassifikasjonssystemLink)
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Klassifikasjonssystem not found")
        // An explicit type, because the FINT model annotates the elements with javax.validation.Valid.
        val klasser: List<KlasseResource?> = klassifikasjonssystem.klasse.orEmpty()
        // A klasse without klasseId cannot be referenced. Skip it instead of failing the whole list.
        val resourceReferences =
            klasser.filterNotNull().filterNot { it.klasseId.isNullOrBlank() }.map { klasse ->
                ResourceReference(
                    klasse.klasseId,
                    ResourceReferenceDisplayNameBuilder()
                        .functionalId(klasse.klasseId)
                        .name(klasse.tittel)
                        .build(),
                )
            }

        return ResponseEntity.ok(resourceReferences)
    }

    @GetMapping("arkivdel")
    @Operation(summary = "List arkivdeler")
    fun getArkivdel(): ResponseEntity<Collection<ResourceReference>> =
        ResponseEntity.ok(
            arkivdelResourceCache
                .distinctValues()
                .mapWithSelfLink { arkivdelResource, selfLink ->
                    ResourceReference(
                        selfLink,
                        ResourceReferenceDisplayNameBuilder()
                            .technicalId(arkivdelResource.systemId)
                            .name(arkivdelResource.tittel)
                            .build(),
                    )
                },
        )

    @GetMapping("arkivressurs")
    @Operation(summary = "List arkivressurser")
    fun getArkivressurs(): ResponseEntity<Collection<ResourceReference>> =
        ResponseEntity.ok(
            arkivressursResourceCache
                .distinctValues()
                .mapWithSelfLink { arkivressurs, selfLink ->
                    val functionalId =
                        arkivressursDisplayNameMapper
                            .findPersonalressursBrukernavn(arkivressurs)
                    val name =
                        arkivressursDisplayNameMapper
                            .findPersonNavn(arkivressurs)
                    val technicalId = arkivressurs.systemId?.identifikatorverdi
                    val displayNameBuilder =
                        ResourceReferenceDisplayNameBuilder()
                            .technicalId(technicalId)
                            .functionalId(functionalId)
                            .name(name)

                    ResourceReference(
                        id = selfLink,
                        displayName = displayNameBuilder.build(),
                        functionalId = functionalId.orEmpty(),
                        name = name.orEmpty(),
                        technicalId = technicalId.orEmpty(),
                    )
                },
        )

    @GetMapping("partrolle")
    @Operation(summary = "List partroller")
    fun getPartRolle(): ResponseEntity<Collection<ResourceReference>> =
        getBegrepResourceReferences(partRolleResourceCache)

    @GetMapping("korrespondanseparttype")
    @Operation(summary = "List korrespondanseparttyper")
    fun getKorrespondansepartType(): ResponseEntity<Collection<ResourceReference>> =
        getBegrepResourceReferences(korrespondansepartTypeResourceCache)

    @GetMapping("tilknyttetregistreringsom")
    @Operation(summary = "List tilknyttet registrering som")
    fun getTilknyttetRegistreringSom(): ResponseEntity<Collection<ResourceReference>> =
        getBegrepResourceReferences(tilknyttetRegistreringSomResourceCache)

    @GetMapping("sakstatus")
    @Operation(summary = "List saksstatuser")
    fun getSakstatus(): ResponseEntity<Collection<ResourceReference>> =
        getBegrepResourceReferences(saksstatusResourceCache)

    @GetMapping("skjermingshjemmel")
    @Operation(summary = "List skjermingshjemler")
    fun getSkjermingshjemmel(): ResponseEntity<Collection<ResourceReference>> =
        getBegrepResourceReferences(skjermingshjemmelResourceCache)

    @GetMapping("tilgangsrestriksjon")
    @Operation(summary = "List tilgangsrestriksjoner")
    fun getTilgangsrestriksjon(): ResponseEntity<Collection<ResourceReference>> =
        getBegrepResourceReferences(tilgangsrestriksjonResourceCache)

    @GetMapping("dokumentstatus")
    @Operation(summary = "List dokumentstatuser")
    fun getDokumentstatus(): ResponseEntity<Collection<ResourceReference>> =
        getBegrepResourceReferences(dokumentStatusResourceCache)

    @GetMapping("dokumenttype")
    @Operation(summary = "List dokumenttyper")
    fun getDokumenttype(): ResponseEntity<Collection<ResourceReference>> =
        getBegrepResourceReferences(dokumentTypeResourceCache)

    @GetMapping("journalstatus")
    @Operation(summary = "List journalstatuser")
    fun getJournalstatus(): ResponseEntity<Collection<ResourceReference>> =
        getBegrepResourceReferences(journalStatusResourceCache)

    @GetMapping("journalposttype")
    @Operation(summary = "List journalposttyper")
    fun getJournalposttype(): ResponseEntity<Collection<ResourceReference>> =
        getBegrepResourceReferences(journalpostTypeResourceCache)

    @GetMapping("saksmappetype")
    @Operation(summary = "List saksmappetyper")
    fun getSaksmappetype(): ResponseEntity<Collection<ResourceReference>> =
        getBegrepResourceReferences(saksmappetypeResourceCache)

    @GetMapping("variantformat")
    @Operation(summary = "List variantformater")
    fun getVariantformat(): ResponseEntity<Collection<ResourceReference>> =
        getBegrepResourceReferences(variantformatResourceCache)

    @GetMapping("format")
    @Operation(summary = "List formater")
    fun getFormat(): ResponseEntity<Collection<ResourceReference>> = getBegrepResourceReferences(formatResourceCache)

    @GetMapping("tilgangsgruppe")
    @Operation(summary = "List tilgangsgrupper")
    fun getTilgangsgruppe(): ResponseEntity<Collection<ResourceReference>> =
        getBegrepResourceReferences(tilgangsgruppeResourceCache)

    private fun <R> getBegrepResourceReferences(
        resourceCache: FlytCache<String, R>,
    ): ResponseEntity<Collection<ResourceReference>>
        where R : Begrep,
              R : FintLinks =
        ResponseEntity.ok(
            resourceCache.distinctValues().mapWithSelfLink { resource, selfLink ->
                ResourceReference(
                    selfLink,
                    ResourceReferenceDisplayNameBuilder()
                        .functionalId(resource.kode)
                        .technicalId(resource.systemId)
                        .name(resource.navn)
                        .build(),
                )
            },
        )

    // A resource without a self link cannot be referenced. Skip it instead of failing the whole list.
    private fun <R : FintLinks> Collection<R>.mapWithSelfLink(
        transform: (R, String) -> ResourceReference,
    ): List<ResourceReference> {
        val skipped = mutableListOf<R>()
        val references =
            mapNotNull { resource ->
                ResourceLinkUtil
                    .getSelfLinks(resource)
                    .firstOrNull()
                    ?.let { selfLink -> transform(resource, selfLink) }
                    ?: run {
                        skipped.add(resource)
                        null
                    }
            }
        if (skipped.isNotEmpty()) {
            log.warn { "Skipped ${skipped.size} ${skipped.first()::class.simpleName} without self link" }
        }
        return references
    }

    private class ResourceReferenceDisplayNameBuilder {
        private var functionalId: String? = null
        private var technicalId: String? = null
        private var name: String? = null

        fun functionalId(functionalId: String?) = apply { this.functionalId = functionalId }

        fun technicalId(technicalId: Identifikator?) = apply { this.technicalId = technicalId?.identifikatorverdi }

        fun technicalId(technicalId: String?) = apply { this.technicalId = technicalId }

        fun name(name: String?) = apply { this.name = name }

        fun build(): String =
            buildList {
                functionalId?.let { add("[$it]") }
                name?.let(::add)
                technicalId?.let { add("#$it") }
            }.joinToString(" ")
    }

    companion object {
        private val log = KotlinLogging.logger {}
    }
}
