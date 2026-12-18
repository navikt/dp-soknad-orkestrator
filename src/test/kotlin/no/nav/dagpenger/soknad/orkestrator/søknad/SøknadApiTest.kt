package no.nav.dagpenger.soknad.orkestrator.søknad

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType.Application.Json
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode.Companion.BadRequest
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.InternalServerError
import io.ktor.http.HttpStatusCode.Companion.NotFound
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.Unauthorized
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.jwt
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import no.nav.dagpenger.soknad.orkestrator.api.auth.AuthFactory.tokenX
import no.nav.dagpenger.soknad.orkestrator.config.objectMapper
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.SeksjonService
import no.nav.dagpenger.soknad.orkestrator.utils.TestApplication.testTokenXToken
import no.nav.dagpenger.soknad.orkestrator.utils.TestApplication.withMockAuthServerAndTestApplication
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.util.UUID.randomUUID

class SøknadApiTest {
    val søknadService = mockk<SøknadService>(relaxed = true)
    val seksjonService = mockk<SeksjonService>(relaxed = true)
    val testModuleFunction: Application.() -> Unit = {
        install(Authentication) {
            jwt("tokenX") {
                tokenX()
            }
        }
        søknadApi(søknadService, seksjonService)
    }

    @Test
    fun `POST søknad returnerer 401 Unauthorized hvis klient ikke er autentisert`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            client.post("/soknad").status shouldBe Unauthorized
        }
    }

    @Test
    fun `POST søknad returnerer 201 Created og søknadId hvis oppretting av søknad er vellykket`() {
        val søknadId = randomUUID()
        every { søknadService.opprett(any()) } returns søknadId

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client
                    .post("/soknad") {
                        header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    }

            response.status shouldBe Created
            response.body() as String shouldBe søknadId.toString()
        }
    }

    @Test
    fun `POST søknad returnerer 500 Internal Server Error hvis oppretting av søknad feiler`() {
        every { søknadService.opprett(any()) } throws IllegalStateException()

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client
                    .post("/soknad") {
                        header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    }

            response.status shouldBe InternalServerError
        }
    }

    @Test
    fun `POST søknad med søknadId returnerer 401 Unauthorized hvis klient ikke er autentisert`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            client.post("/soknad/${randomUUID()}").status shouldBe Unauthorized
        }
    }

    @Test
    fun `POST søknad med søknadId returnerer 200 OK hvis markering av søknaden som innsendt går bra`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client
                    .post("/soknad/${randomUUID()}") {
                        header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    }

            response.status shouldBe OK
        }
    }

    @Test
    fun `POST søknad med søknadId returnerer 400 BAD REQUEST hvis søknadId ikke er en UUID`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client
                    .post("/soknad/ikke-en-uuid") {
                        header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    }

            response.status shouldBe BadRequest
        }
    }

    @Test
    fun `POST søknad med søknadId returnerer 500 Internal Server Error hvis markering av søknaden som innsendt feiler`() {
        every { søknadService.sendInn(any(), any()) } throws IllegalStateException()

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client
                    .post("/soknad/${randomUUID()}") {
                        header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    }

            response.status shouldBe InternalServerError
        }
    }

    @Test
    fun `GET mine-soknader returnerer 401 Unauthorized hvis klient ikke er autentisert`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            client.get("/soknad/mine-soknader").status shouldBe Unauthorized
        }
    }

    @Test
    fun `GET mine-soknader returnerer 200 OK og liste med søknader for brukeren`() {
        val søknadId = randomUUID()
        val innsendtTimestamp = LocalDateTime.now()
        every { søknadService.hentSøknaderForIdent(any()) } returns
            listOf(
                SøknadForIdent(
                    søknadId = søknadId,
                    innsendtTimestamp = innsendtTimestamp,
                    status = "Innsendt",
                    søknadVedtak = null,
                    tittel = "Søknad om dagpenger",
                ),
            )

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/mine-soknader") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe OK
            response.body() as String shouldContain søknadId.toString()
            response.body() as String shouldContain "Innsendt"
            response.body() as String shouldContain "Søknad om dagpenger"
        }
    }

    @Test
    fun `GET mine-soknader returnerer 200 OK og tom liste hvis brukeren ikke har søknader`() {
        every { søknadService.hentSøknaderForIdent(any()) } returns emptyList()

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/mine-soknader") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe OK
            response.body() as String shouldBe "[]"
        }
    }

    @Test
    fun `GET mine-soknader returnerer 500 Internal Server Error hvis henting av søknader feiler`() {
        every { søknadService.hentSøknaderForIdent(any()) } throws IllegalStateException()

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/mine-soknader") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe InternalServerError
        }
    }

    @Test
    fun `GET søknad progress returnerer 200 OK og liste av seksjoner lagret`() {
        every { seksjonService.hentSeksjonIdForAlleLagredeSeksjoner(any(), any()) } returns
            listOf(
                "din-situasjon",
                "utdanning",
                "barnetillegg",
            )

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/${randomUUID()}/progress") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe OK
            response.body() as String shouldBe "{\"seksjoner\":[\"din-situasjon\",\"utdanning\",\"barnetillegg\"]}"
        }
    }

    @Test
    fun `GET søknad progress returnerer 404 Not Found ingen seksjoner er lagret`() {
        every { seksjonService.hentSeksjonIdForAlleLagredeSeksjoner(any(), any()) } returns
            listOf()

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/${randomUUID()}/progress") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe NotFound
            response.body() as String shouldBe "{\"seksjoner\":[]}"
        }
    }

    @Test
    fun `GET søknad progress returnerer 500 Internal Server Error hvis kall fra repository kaster IllegalStateException`() {
        every { seksjonService.hentSeksjonIdForAlleLagredeSeksjoner(any(), any()) } throws IllegalStateException()
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/${randomUUID()}/progress") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe InternalServerError
        }
    }

    @Test
    fun `GET søknad progress returnerer 401 Unauthorized hvis klient ikke er autentisert`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            client.get("/soknad/${randomUUID()}/progress").status shouldBe Unauthorized
        }
    }

    @Test
    fun `GET søknad progress returnerer 400 Bad Request hvis søknadId ikke er en UUID`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/ikke-en-uuid/progress") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe BadRequest
            response.body() as String shouldContain "Kunne ikke parse søknadId parameter ikke-en-uuid til UUID"
        }
    }

    @Test
    fun `GET dokumentasjonskrav returnerer 200 OK og liste med dokumentasjonskrav på søknaden`() {
        every { søknadService.hentDokumentasjonskrav(any(), any()) } returns
            listOf(
                "{\"dokumentasjonskrav\": true}",
                "{\"dokumentasjonskrav2\": true}",
            )

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/${randomUUID()}/dokumentasjonskrav") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }
            response.status shouldBe OK
            response.body() as String shouldBe """["{\"dokumentasjonskrav\": true}","{\"dokumentasjonskrav2\": true}"]"""
        }
    }

    @Test
    fun `GET dokumentasjonskrav returnerer 404 Not Found hvis søknaden ikke har dokumentasjonskrav`() {
        every { søknadService.hentDokumentasjonskrav(any(), any()) } returns
            listOf()

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/${randomUUID()}/dokumentasjonskrav") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe NotFound
        }
    }

    @Test
    fun `GET dokumentasjonskrav returnerer 500 Internal Server Error hvis kall fra repository kaster IllegalStateException`() {
        every { søknadService.hentDokumentasjonskrav(any(), any()) } throws IllegalStateException()
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/${randomUUID()}/dokumentasjonskrav") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe InternalServerError
        }
    }

    @Test
    fun `GET dokumentasjonskrav returnerer 401 Unauthorized hvis klient ikke er autentisert`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            client.get("/soknad/${randomUUID()}/dokumentasjonskrav").status shouldBe Unauthorized
        }
    }

    @Test
    fun `GET dokumentasjonskrav returnerer 400 Bad Request hvis søknadId ikke er en UUID`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/ikke-en-uuid/dokumentasjonskrav") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe BadRequest
            response.body() as String shouldContain "Kunne ikke parse søknadId parameter ikke-en-uuid til UUID"
        }
    }

    @Test
    fun `DELETE søknad med søknadId returnerer 200 OK hvis sletting av seksjoner går bra`() {
        val søknadId = randomUUID()
        every {
            søknadService.slettSøknadOgInkrementerMetrikk(søknadId, any(), "ny")
        } returns Unit

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.delete("/soknad/$søknadId") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe OK
        }
    }

    @Test
    fun `DELETE søknad med søknadId returnerer 401 Unauthorized hvis klient ikke er autentisert`() {
        val søknadId = randomUUID()

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.delete("/soknad/$søknadId")

            response.status shouldBe Unauthorized
        }
    }

    @Test
    fun `DELETE søknad med søknadId returnerer 400 Bad Request hvis søknadId ikke er en UUID`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.delete("/soknad/ikke-en-uuid") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe BadRequest
            response.body() as String shouldContain "Kunne ikke parse søknadId parameter ikke-en-uuid til UUID"
        }
    }

    @Test
    fun `DELETE søknad returnerer 500 Internal Server Error hvis sletting av seksjoner feiler`() {
        val søknadId = randomUUID()
        every {
            søknadService.slettSøknadOgInkrementerMetrikk(søknadId, any(), "ny")
        } throws IllegalStateException()

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.delete("/soknad/$søknadId") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe InternalServerError
        }
    }

    @Test
    fun `PUT søknadpersonalia returnerer 401 Unauthorized hvis klient ikke er autentisert`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            client.put("/soknad/${randomUUID()}/personalia").status shouldBe Unauthorized
        }
    }

    @Test
    fun `PUT søknadPersonalia returnerer 200 OK hvis lagring av søknadpersonalia er vellykket`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.put("/soknad/${randomUUID()}/personalia") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    contentType(Json)
                    setBody(
                        PutSøknadPersonaliaRequestBody(
                            fornavn = "fornavn",
                            etternavn = "etternavn",
                            alder = "26",
                        ),
                    )
                }

            response.status shouldBe OK
        }
    }

    @Test
    fun `PUT søknadPersonalia returnerer 400 Bad Requerst hvis søknadId ikke er en UUID`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.put("/soknad/ikke-en-uuid/personalia") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    contentType(Json)
                    setBody(
                        PutSøknadPersonaliaRequestBody(
                            fornavn = "fornavn",
                            etternavn = "etternavn",
                            alder = "26",
                        ),
                    )
                }

            response.status shouldBe BadRequest
        }
    }

    @Test
    fun `PUT søknadPersonalia returnerer 500 Internal Server Error hvis lagring av søknadpersonalia feiler`() {
        every { søknadService.lagrePersonalia(any()) } throws IllegalStateException()

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client
                    .put("/soknad/${randomUUID()}/personalia") {
                        header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                        contentType(Json)
                        setBody(
                            PutSøknadPersonaliaRequestBody(
                                fornavn = "fornavn",
                                etternavn = "etternavn",
                                alder = "26",
                            ),
                        )
                    }

            response.status shouldBe InternalServerError
        }
    }

    @Test
    fun `GET sistoppdatert returnerer tidspunkt for når søknaden sist ble oppdatert`() {
        val søknadId = randomUUID()
        val sistOppdatertTidspunkt = LocalDateTime.now()
        every { søknadService.hentSistOppdatertTidspunkt(søknadId) } returns sistOppdatertTidspunkt

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/$søknadId/sistoppdatert") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe OK
            response.body() as String shouldBe objectMapper.writeValueAsString(sistOppdatertTidspunkt)
        }
    }

    @Test
    fun `GET sistoppdatert returnerer 404 Not Found hvis tidspunkt for når søknaden sist ble oppdatert ikke finnes`() {
        val søknadId = randomUUID()
        every { søknadService.hentSistOppdatertTidspunkt(søknadId) } returns null

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/$søknadId/sistoppdatert") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe NotFound
        }
    }

    @Test
    fun `GET sistoppdatert returnerer 401 Unauthorized hvis klient ikke er autentisert`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            client.get("/soknad/${randomUUID()}/sistoppdatert").status shouldBe Unauthorized
        }
    }

    @Test
    fun `GET sistoppdatert returnerer 400 Bad Request hvis søknadId ikke er en UUID`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/soknad/ikke-en-uuid/sistoppdatert") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe BadRequest
            response.body() as String shouldContain "Kunne ikke parse søknadId parameter ikke-en-uuid til UUID"
        }
    }

    @Test
    fun `tokenX-søknadsrutene svarer 404 for manuelt registrerte søknader`() {
        // given
        val søknadId = randomUUID()
        every { søknadService.erManuellSøknad(søknadId) } returns true

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            // when
            val auth: HttpRequestBuilder.() -> Unit = {
                header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
            }
            val sendInn = client.post("/soknad/$søknadId", auth)
            val slett = client.delete("/soknad/$søknadId", auth)
            val progress = client.get("/soknad/$søknadId/progress", auth)
            val dokumentasjonskrav = client.get("/soknad/$søknadId/dokumentasjonskrav", auth)
            val sistOppdatert = client.get("/soknad/$søknadId/sistoppdatert", auth)
            val personalia =
                client.put("/soknad/$søknadId/personalia") {
                    auth()
                    contentType(Json)
                    setBody(PutSøknadPersonaliaRequestBody(fornavn = "fornavn", etternavn = "etternavn", alder = "26"))
                }

            // then
            sendInn.status shouldBe NotFound
            slett.status shouldBe NotFound
            progress.status shouldBe NotFound
            dokumentasjonskrav.status shouldBe NotFound
            sistOppdatert.status shouldBe NotFound
            personalia.status shouldBe NotFound
            sendInn.bodyAsText() shouldBe "Fant ikke søknad $søknadId"
            sendInn.bodyAsText() shouldNotContain "saksbehandler"
            verify(exactly = 0) { søknadService.sendInn(any(), any()) }
            verify(exactly = 0) { søknadService.slettSøknadOgInkrementerMetrikk(any(), any(), any()) }
            verify(exactly = 0) { søknadService.lagrePersonalia(any()) }
        }
    }
}
