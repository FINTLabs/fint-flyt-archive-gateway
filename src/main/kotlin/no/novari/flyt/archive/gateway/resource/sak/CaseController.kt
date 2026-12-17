package no.novari.flyt.archive.gateway.resource.sak

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import no.novari.fint.model.resource.arkiv.noark.SakResource
import no.novari.flyt.security.UrlPaths.INTERNAL_API
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

@RestController
@RequestMapping("$INTERNAL_API/arkiv/saker")
@Tag(name = "Saker", description = "Oppslag mot arkivsaker.")
class CaseController(
    private val caseService: CaseService,
) {
    @GetMapping("{caseYear}/{caseNumber}/tittel")
    @Operation(
        summary = "Hent sakstittel",
        description = "Henter tittel for en sak ved å slå opp mappeId på formatet saksår/saksnummer.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "Sakstittel funnet."),
            ApiResponse(
                responseCode = "404",
                description = "Fant ingen sak med oppgitt mappeId.",
                content = [
                    Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = Schema(implementation = ProblemDetail::class),
                    ),
                ],
            ),
            ApiResponse(
                responseCode = "502",
                description = "FINT svarte med feil, kunne ikke nås eller ga en sak uten tittel.",
                content = [
                    Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = Schema(implementation = ProblemDetail::class),
                    ),
                ],
            ),
            ApiResponse(
                responseCode = "504",
                description = "FINT svarte ikke i tide.",
                content = [
                    Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = Schema(implementation = ProblemDetail::class),
                    ),
                ],
            ),
        ],
    )
    fun getCaseTitle(
        @Parameter(description = "Saksår i arkivet.", example = "2024")
        @PathVariable caseYear: String,
        @Parameter(description = "Saksnummer i arkivet.", example = "123")
        @PathVariable caseNumber: String,
    ): ResponseEntity<CaseTitle> {
        val sak = findCase(caseYear, caseNumber)
        // 404 means no such case. A case without a title is an incomplete answer from FINT, not a missing case.
        val title =
            sak.tittel?.takeIf(String::isNotBlank)
                ?: throw ResponseStatusException(HttpStatus.BAD_GATEWAY, "FINT returned a case without tittel")

        return ResponseEntity.ok(CaseTitle(title))
    }

    @GetMapping("{caseYear}/{caseNumber}/finnes")
    @Operation(
        summary = "Sjekk om sak finnes",
        description =
            "Sjekker om det finnes en sak med mappeId på formatet saksår/saksnummer. Svaret har ingen body, " +
                "så ingen saksdata som tittel kommer ut.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "204", description = "Saken finnes."),
            ApiResponse(
                responseCode = "404",
                description = "Fant ingen sak med oppgitt mappeId.",
                content = [
                    Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = Schema(implementation = ProblemDetail::class),
                    ),
                ],
            ),
            ApiResponse(
                responseCode = "502",
                description = "FINT svarte med feil eller kunne ikke nås.",
                content = [
                    Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = Schema(implementation = ProblemDetail::class),
                    ),
                ],
            ),
            ApiResponse(
                responseCode = "504",
                description = "FINT svarte ikke i tide.",
                content = [
                    Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = Schema(implementation = ProblemDetail::class),
                    ),
                ],
            ),
        ],
    )
    fun caseExists(
        @Parameter(description = "Saksår i arkivet.", example = "2024")
        @PathVariable caseYear: String,
        @Parameter(description = "Saksnummer i arkivet.", example = "123")
        @PathVariable caseNumber: String,
    ): ResponseEntity<Void> {
        findCase(caseYear, caseNumber)
        return ResponseEntity.noContent().build()
    }

    private fun findCase(
        caseYear: String,
        caseNumber: String,
    ): SakResource {
        val mappeId = "$caseYear/$caseNumber"
        return caseService.findByMappeId(mappeId)
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Case with mappeId=$mappeId could not be found")
    }
}
