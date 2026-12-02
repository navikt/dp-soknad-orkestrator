package no.nav.dagpenger.soknad.orkestrator.arbeidsforhold

import io.kotest.matchers.shouldBe
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.jwt
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import no.nav.dagpenger.soknad.orkestrator.api.auth.AuthFactory.tokenX
import no.nav.dagpenger.soknad.orkestrator.config.objectMapper
import no.nav.dagpenger.soknad.orkestrator.utils.TestApplication.DEFAULT_DUMMY_FODSELSNUMMER
import no.nav.dagpenger.soknad.orkestrator.utils.TestApplication.testAzureADToken
import no.nav.dagpenger.soknad.orkestrator.utils.TestApplication.testTokenXToken
import no.nav.dagpenger.soknad.orkestrator.utils.TestApplication.withMockAuthServerAndTestApplication
import java.time.LocalDate
import kotlin.test.Test

class ArbeidsforholdApiTest {
    private val arbeidsforholdService = mockk<ArbeidsforholdService>()
    private val testModuleFunction: Application.() -> Unit = {
        install(Authentication) {
            jwt("tokenX") {
                tokenX()
            }
        }
        arbeidsforholdApi(arbeidsforholdService)
    }

    @Test
    fun `GET arbeidsforhold uten token returnerer 401`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            client.get("/arbeidsforhold").status shouldBe HttpStatusCode.Unauthorized
        }
        coVerify(exactly = 0) { arbeidsforholdService.hentArbeidsforhold(any(), any()) }
    }

    @Test
    fun `GET arbeidsforhold med Azure AD token returnerer 401`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            client
                .get("/arbeidsforhold") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }.status shouldBe HttpStatusCode.Unauthorized
        }
        coVerify(exactly = 0) { arbeidsforholdService.hentArbeidsforhold(any(), any()) }
    }

    @Test
    fun `GET arbeidsforhold med TokenX returnerer arbeidsforhold og videresender ident og token`() {
        val arbeidsforhold =
            listOf(
                Arbeidsforhold(
                    id = "12345",
                    organisasjonsnummer = "910825518",
                    organisasjonsnavn = "Arbeidsgiver",
                    startdato = LocalDate.of(2020, 1, 1),
                    sluttdato = LocalDate.of(2025, 12, 31),
                    sluttårsak = "arbeidstakerHarSagtOpp",
                    arbeidstidsordning = "ikkeSkift",
                    permitteringer = listOf(Permittering("permittering", LocalDate.of(2025, 1, 1), 50.0)),
                ),
            )
        coEvery { arbeidsforholdService.hentArbeidsforhold(DEFAULT_DUMMY_FODSELSNUMMER, testTokenXToken) } returns arbeidsforhold

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/arbeidsforhold") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe HttpStatusCode.OK
            objectMapper.readTree(response.bodyAsText()) shouldBe
                objectMapper.readTree(
                    """
                    [
                      {
                        "id": "12345",
                        "organisasjonsnummer": "910825518",
                        "organisasjonsnavn": "Arbeidsgiver",
                        "startdato": "2020-01-01",
                        "sluttdato": "2025-12-31",
                        "sluttårsak": "arbeidstakerHarSagtOpp",
                        "arbeidstidsordning": "ikkeSkift",
                        "permitteringer": [
                          {"kode": "permittering", "startdato": "2025-01-01", "prosent": 50.0}
                        ]
                      }
                    ]
                    """.trimIndent(),
                )
        }
        coVerify(exactly = 1) { arbeidsforholdService.hentArbeidsforhold(DEFAULT_DUMMY_FODSELSNUMMER, testTokenXToken) }
    }
}
