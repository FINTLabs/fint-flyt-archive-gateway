package no.novari.flyt.archive.gateway.sak

import no.novari.fint.model.resource.arkiv.noark.SakResource
import no.novari.flyt.archive.gateway.resource.sak.CaseController
import no.novari.flyt.archive.gateway.resource.sak.CaseService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.whenever
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException

@ExtendWith(MockitoExtension::class)
class CaseControllerTest {
    @Mock
    lateinit var caseService: CaseService

    @Mock
    lateinit var sakResource: SakResource

    private lateinit var caseController: CaseController

    @BeforeEach
    fun setUp() {
        caseController = CaseController(caseService)
    }

    @Test
    fun `caseExists returns 204 when case is found`() {
        whenever(caseService.findByMappeId("2023/102")).thenReturn(sakResource)

        val response = caseController.caseExists("2023", "102")

        assertThat(response.statusCode).isEqualTo(HttpStatus.NO_CONTENT)
        assertThat(response.body).isNull()
    }

    @Test
    fun `caseExists returns 404 when case is not found`() {
        whenever(caseService.findByMappeId("2023/101")).thenReturn(null)

        assertThatThrownBy { caseController.caseExists("2023", "101") }
            .isInstanceOf(ResponseStatusException::class.java)
            .hasMessageContaining("Case with mappeId=2023/101 could not be found")
    }
}
