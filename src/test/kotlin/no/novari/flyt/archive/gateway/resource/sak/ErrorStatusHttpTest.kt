package no.novari.flyt.archive.gateway.resource.sak

import com.sun.net.httpserver.HttpServer
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import no.novari.flyt.archive.gateway.FintArchiveRestClientConfiguration
import no.novari.flyt.archive.gateway.GlobalExceptionHandler
import no.novari.flyt.archive.gateway.HttpClientConfiguration
import no.novari.flyt.archive.gateway.PasswordGrantAuthorizedClientProvider
import no.novari.flyt.archive.gateway.resource.kodeverk.CodelistController
import no.novari.flyt.archive.gateway.resource.web.FintArchiveResourceClient
import no.novari.flyt.archive.gateway.resource.web.FintArchiveResourceClientProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.mock
import org.springdoc.core.configuration.SpringDocConfiguration
import org.springdoc.core.configuration.SpringDocKotlinConfiguration
import org.springdoc.core.properties.SpringDocConfigProperties
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration
import org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpRequest
import org.springframework.http.MediaType
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.net.URI
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Case lookups through a real Tomcat against a fake FINT and FINT token endpoint, for both the frontend and the
 * internal client API. The FINT client is wired as in production: request factory, authorized client manager with
 * the password grant and refresh token providers, and the OAuth 2.0 interceptor.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    classes = [ErrorStatusHttpTest.TestApplication::class],
)
class ErrorStatusHttpTest(
    @param:LocalServerPort private val port: Int,
    @param:Autowired private val authorizedClientService: OAuth2AuthorizedClientService,
) {
    private val client = RestClient.builder().baseUrl("http://localhost:$port").build()

    @BeforeEach
    fun setUp() {
        fint = FintAnswer(200, """{"tittel":"Tittel"}""")
        passwordGrant = FintAnswer(200, TOKEN)
        refreshGrant = FintAnswer(200, TOKEN)
        fintBaseUrl = fintServerUrl
        tokenRequests.clear()
        // No request is authenticated here, so the interceptor stores the FINT token for the anonymous principal.
        authorizedClientService.removeAuthorizedClient(REGISTRATION_ID, "anonymousUser")
    }

    @ParameterizedTest
    @ValueSource(strings = [TITLE_PATH, CLIENT_PATH, CLIENT_FILTERED_PATH])
    fun `sak found in FINT gives 200`(path: String) {
        assertThat(get(path).status).isEqualTo(200)
        assertThat(tokenRequests).containsExactly("password")
    }

    // Only existence counts, so a sak without tittel still exists, and nothing from the sak is returned.
    @ParameterizedTest
    @ValueSource(strings = ["""{"tittel":"Tittel"}""", "{}", """{"tittel":" "}"""])
    fun `sak found in FINT gives 204 without body for the existence check`(body: String) {
        fint = FintAnswer(200, body)

        val response = get(EXISTS_PATH)

        assertThat(response.status).isEqualTo(204)
        assertThat(response.raw).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = [TITLE_PATH, EXISTS_PATH, CLIENT_PATH, CLIENT_FILTERED_PATH])
    fun `sak not found in FINT gives 404`(path: String) {
        fint = FintAnswer(404, "")

        val response = get(path)

        assertThat(response.status).isEqualTo(404)
        assertProblemDetail(response)
        assertThat(response.body?.get("detail")?.asString()).contains("could not be found")
    }

    @ParameterizedTest
    @ValueSource(strings = [TITLE_PATH, EXISTS_PATH, CLIENT_PATH, CLIENT_FILTERED_PATH])
    fun `FINT error gives 502 without the FINT body`(path: String) {
        fint = FintAnswer(500, "SECRET")

        val response = get(path)

        assertThat(response.status).isEqualTo(502)
        assertProblemDetail(response)
        assertThat(response.raw).doesNotContain("SECRET")
    }

    @ParameterizedTest
    @ValueSource(ints = [400, 401, 403, 503])
    fun `other FINT statuses than 404 give 502`(fintStatus: Int) {
        fint = FintAnswer(fintStatus, "")

        assertThat(get(TITLE_PATH).status).isEqualTo(502)
        assertThat(get(EXISTS_PATH).status).isEqualTo(502)
        assertThat(get(CLIENT_PATH).status).isEqualTo(502)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "{", "[]"])
    fun `empty or unreadable FINT body gives 502`(body: String) {
        fint = FintAnswer(200, body)

        assertThat(get(TITLE_PATH).status).isEqualTo(502)
        assertThat(get(EXISTS_PATH).status).isEqualTo(502)
        assertThat(get(CLIENT_PATH).status).isEqualTo(502)
    }

    // A case without a title is an incomplete answer from FINT, not a missing case, so not «Ingen treff».
    @ParameterizedTest
    @ValueSource(strings = ["{}", """{"tittel":null}""", """{"tittel":""}""", """{"tittel":" "}"""])
    fun `sak without tittel gives 502 for the title`(body: String) {
        fint = FintAnswer(200, body)

        val response = get(TITLE_PATH)

        assertThat(response.status).isEqualTo(502)
        assertProblemDetail(response)
        assertThat(response.body?.get("detail")?.asString()).isEqualTo("FINT returned a case without tittel")
    }

    @Test
    fun `FINT not reachable gives 502`() {
        fintBaseUrl = "http://localhost:1"

        assertThat(get(TITLE_PATH).status).isEqualTo(502)
        assertThat(get(EXISTS_PATH).status).isEqualTo(502)
        assertThat(get(CLIENT_PATH).status).isEqualTo(502)
    }

    @ParameterizedTest
    @ValueSource(strings = [TITLE_PATH, EXISTS_PATH, CLIENT_PATH, CLIENT_FILTERED_PATH])
    fun `FINT timeout gives 504`(path: String) {
        fint = FintAnswer(200, """{"tittel":"Tittel"}""", delay = FINT_READ_TIMEOUT.multipliedBy(4))

        val response = get(path)

        assertThat(response.status).isEqualTo(504)
        assertProblemDetail(response)
    }

    // A token failure must never look like a missing sak (404) or a bad request from the client (400).
    @ParameterizedTest
    @ValueSource(
        strings = [
            "400|",
            "400|{",
            "400|[]",
            """400|{"error":"invalid_grant"}""",
            "401|",
            "404|",
            "500|SECRET",
            "200|",
            "200|{",
        ],
    )
    fun `token failure gives 502 on both APIs`(answer: String) {
        val (status, body) = answer.split("|", limit = 2)
        passwordGrant = FintAnswer(status.toInt(), body)

        for (path in listOf(TITLE_PATH, EXISTS_PATH, CLIENT_PATH)) {
            val response = get(path)

            assertThat(response.status).describedAs(path).isEqualTo(502)
            assertProblemDetail(response)
            assertThat(response.raw).doesNotContain("SECRET")
        }
    }

    @ParameterizedTest
    @ValueSource(strings = [TITLE_PATH, EXISTS_PATH, CLIENT_PATH])
    fun `token timeout gives 504`(path: String) {
        passwordGrant = FintAnswer(200, TOKEN, delay = FINT_READ_TIMEOUT.multipliedBy(4))

        val response = get(path)

        assertThat(response.status).isEqualTo(504)
        assertProblemDetail(response)
    }

    @ParameterizedTest
    @ValueSource(strings = ["400|", "400|{", "404|", "200|"])
    fun `refresh failure gives 502`(answer: String) {
        val (status, body) = answer.split("|", limit = 2)
        passwordGrant = FintAnswer(200, TOKEN_WITH_REFRESH)
        assertThat(get(TITLE_PATH).status).isEqualTo(200)
        refreshGrant = FintAnswer(status.toInt(), body)

        val response = get(CLIENT_PATH)

        assertThat(tokenRequests).containsExactly("password", "refresh_token")
        assertThat(response.status).isEqualTo(502)
        assertProblemDetail(response)
    }

    @Test
    fun `refresh timeout gives 504`() {
        passwordGrant = FintAnswer(200, TOKEN_WITH_REFRESH)
        assertThat(get(TITLE_PATH).status).isEqualTo(200)
        refreshGrant = FintAnswer(200, TOKEN, delay = FINT_READ_TIMEOUT.multipliedBy(4))

        val response = get(CLIENT_PATH)

        assertThat(tokenRequests).containsExactly("password", "refresh_token")
        assertThat(response.status).isEqualTo(504)
    }

    @Test
    fun `invalid archiveInstanceId gives 400`() {
        val response = get("/api/intern-klient/arkiv/saker?archiveInstanceId=2023/1-[x]")

        assertThat(response.status).isEqualTo(400)
        assertProblemDetail(response)
    }

    @Test
    fun `unknown klassifikasjonssystem gives 404 with detail`() {
        val response = get("/api/intern/arkiv/kodeverk/klasse?klassifikasjonssystemLink=unknown")

        assertThat(response.status).isEqualTo(404)
        assertProblemDetail(response)
        assertThat(response.body?.get("detail")?.asString()).isEqualTo("Klassifikasjonssystem not found")
    }

    @Test
    fun `wrong method gives 405 with Allow`() {
        val response = exchange(HttpMethod.DELETE, TITLE_PATH)

        assertThat(response.status).isEqualTo(405)
        assertThat(response.headers.allow).contains(HttpMethod.GET)
        assertProblemDetail(response)
    }

    @Test
    fun `unknown route gives 404 problem detail`() {
        val response = get("/api/intern/arkiv/unknown")

        assertThat(response.status).isEqualTo(404)
        assertProblemDetail(response)
    }

    @Test
    fun `every documented error response is a problem detail`() {
        val operations =
            get("/v3/api-docs").body?.get("paths")?.properties().orEmpty().flatMap { path ->
                path.value.properties().map { "${it.key.uppercase()} ${path.key}" to it.value }
            }
        val errorResponses =
            operations.flatMap { (operation, node) ->
                node
                    .get("responses")
                    .properties()
                    .filter { it.key.toInt() >= 400 }
                    .map { "$operation ${it.key}" to it.value }
            }

        assertThat(errorResponses.filterNot { (_, response) -> response.isProblemDetail() }.map { it.first }).isEmpty()
        assertThat(errorResponses.map { it.first }).contains(
            "GET /api/intern/arkiv/saker/{caseYear}/{caseNumber}/tittel 502",
            "GET /api/intern/arkiv/saker/{caseYear}/{caseNumber}/tittel 504",
            "GET /api/intern/arkiv/saker/{caseYear}/{caseNumber}/finnes 404",
            "GET /api/intern/arkiv/saker/{caseYear}/{caseNumber}/finnes 502",
            "GET /api/intern/arkiv/saker/{caseYear}/{caseNumber}/finnes 504",
            "GET /api/intern-klient/arkiv/saker/{caseYear}/{caseNumber} 504",
            "GET /api/intern-klient/arkiv/saker 400",
            "GET /api/intern-klient/arkiv/saker 504",
            "GET /api/intern/arkiv/kodeverk/klasse 404",
        )
    }

    private fun JsonNode.isProblemDetail(): Boolean =
        get("content")
            ?.properties()
            ?.singleOrNull()
            ?.let {
                it.key == MediaType.APPLICATION_PROBLEM_JSON_VALUE &&
                    it.value.toString().contains(
                        "ProblemDetail",
                    )
            }
            ?: false

    private fun assertProblemDetail(response: Response) {
        assertThat(response.headers.contentType?.isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue()
        assertThat(response.body?.get("status")?.asInt()).isEqualTo(response.status)
    }

    private fun get(path: String) = exchange(HttpMethod.GET, path)

    private fun exchange(
        method: HttpMethod,
        path: String,
    ): Response =
        client
            .method(method)
            .uri(path)
            .exchange { _, response ->
                val raw = response.body.readAllBytes().decodeToString()
                Response(
                    status = response.statusCode.value(),
                    headers = response.headers,
                    raw = raw,
                    body = raw.takeIf(String::isNotBlank)?.let(jsonMapper::readTree),
                )
            }

    private data class Response(
        val status: Int,
        val headers: HttpHeaders,
        val raw: String,
        val body: JsonNode?,
    )

    private data class FintAnswer(
        val status: Int,
        val body: String,
        val delay: Duration = Duration.ZERO,
    )

    @SpringBootConfiguration
    @ImportAutoConfiguration(
        TomcatServletWebServerAutoConfiguration::class,
        DispatcherServletAutoConfiguration::class,
        WebMvcAutoConfiguration::class,
        HttpMessageConvertersAutoConfiguration::class,
        JacksonAutoConfiguration::class,
        ErrorMvcAutoConfiguration::class,
        SpringDocConfiguration::class,
        SpringDocConfigProperties::class,
        SpringDocWebMvcConfiguration::class,
        SpringDocKotlinConfiguration::class,
    )
    @Import(
        CaseController::class,
        InternalClientCaseController::class,
        CaseService::class,
        GlobalExceptionHandler::class,
    )
    class TestApplication {
        @Bean
        fun clientHttpRequestFactory(): ClientHttpRequestFactory =
            HttpClientConfiguration()
                .apply {
                    connectTimeout = Duration.ofSeconds(2)
                    defaultResponseTimeout = FINT_READ_TIMEOUT
                }.clientHttpRequestFactory()

        @Bean
        fun clientRegistrationRepository(): ClientRegistrationRepository =
            InMemoryClientRegistrationRepository(
                ClientRegistration
                    .withRegistrationId(REGISTRATION_ID)
                    .authorizationGrantType(PasswordGrantAuthorizedClientProvider.PASSWORD)
                    .clientId("client")
                    .clientSecret("secret")
                    .tokenUri("$fintServerUrl/token")
                    .build(),
            )

        @Bean
        fun authorizedClientService(
            clientRegistrationRepository: ClientRegistrationRepository,
        ): OAuth2AuthorizedClientService = InMemoryOAuth2AuthorizedClientService(clientRegistrationRepository)

        @Bean
        fun fintArchiveResourceClient(
            clientHttpRequestFactory: ClientHttpRequestFactory,
            clientRegistrationRepository: ClientRegistrationRepository,
            authorizedClientService: OAuth2AuthorizedClientService,
            jsonMapper: JsonMapper,
        ): FintArchiveResourceClient {
            val configuration =
                FintArchiveRestClientConfiguration().apply {
                    baseUrl = fintServerUrl
                    username = "user"
                    password = "password"
                    registrationId = REGISTRATION_ID
                }
            val authorizedClientManager =
                configuration.fintArchiveAuthorizedClientManager(
                    clientRegistrationRepository,
                    authorizedClientService,
                    clientHttpRequestFactory,
                )
            // The FINT base URL is read per request, so a test can point FINT somewhere else.
            val builder =
                RestClient.builder().requestInterceptor { request, body, execution ->
                    val uri = URI.create(fintBaseUrl + request.uri.rawPath)
                    execution.execute(
                        object : HttpRequest by request {
                            override fun getURI() = uri
                        },
                        body,
                    )
                }
            return FintArchiveResourceClient(
                FintArchiveResourceClientProperties(),
                configuration.fintRestClient(builder, clientHttpRequestFactory, authorizedClientManager),
                SimpleMeterRegistry(),
                mock(),
                jsonMapper,
            )
        }

        @Bean
        fun codelistController(): CodelistController =
            CodelistController(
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
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
            )
    }

    companion object {
        private const val TITLE_PATH = "/api/intern/arkiv/saker/2023/1/tittel"
        private const val EXISTS_PATH = "/api/intern/arkiv/saker/2023/1/finnes"
        private const val CLIENT_PATH = "/api/intern-klient/arkiv/saker/2023/1"
        private const val CLIENT_FILTERED_PATH = "/api/intern-klient/arkiv/saker?archiveInstanceId=2023/1-[1]"
        private const val REGISTRATION_ID = "fint"

        // Expires within the provider's clock skew, so every request needs a new token or a refresh.
        private const val TOKEN = """{"access_token":"token","token_type":"Bearer","expires_in":1}"""
        private const val TOKEN_WITH_REFRESH =
            """{"access_token":"token","token_type":"Bearer","expires_in":1,"refresh_token":"refresh"}"""
        private val FINT_READ_TIMEOUT: Duration = Duration.ofMillis(300)
        private val jsonMapper = JsonMapper()

        @Volatile
        private var fint = FintAnswer(200, "")

        @Volatile
        private var passwordGrant = FintAnswer(200, TOKEN)

        @Volatile
        private var refreshGrant = FintAnswer(200, TOKEN)

        @Volatile
        private var fintBaseUrl = ""

        private val tokenRequests = CopyOnWriteArrayList<String>()

        private val fintServer: HttpServer =
            HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
                executor = Executors.newCachedThreadPool()
                createContext("/") { exchange ->
                    val answer =
                        if (exchange.requestURI.path == "/token") {
                            val grantType =
                                exchange.requestBody
                                    .readAllBytes()
                                    .decodeToString()
                                    .split("&")
                                    .first { it.startsWith("grant_type=") }
                                    .substringAfter("=")
                            tokenRequests.add(grantType)
                            if (grantType == "refresh_token") refreshGrant else passwordGrant
                        } else {
                            fint
                        }
                    Thread.sleep(answer.delay.toMillis())
                    val bytes = answer.body.toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(answer.status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
                start()
            }
        private val fintServerUrl = "http://localhost:${fintServer.address.port}"

        @JvmStatic
        @AfterAll
        fun stopFint() {
            fintServer.stop(0)
        }
    }
}
