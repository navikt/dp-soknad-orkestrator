package no.nav.dagpenger.soknad.orkestrator.søknad.seksjon

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode.Companion.BadRequest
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
import no.nav.dagpenger.soknad.orkestrator.søknad.SøknadService
import no.nav.dagpenger.soknad.orkestrator.utils.TestApplication.testTokenXToken
import no.nav.dagpenger.soknad.orkestrator.utils.TestApplication.withMockAuthServerAndTestApplication
import kotlin.test.Test

class SeksjonApiTest {
    val seksjonService: SeksjonService = mockk<SeksjonService>(relaxed = true)
    val testModuleFunction: Application.() -> Unit = {
        install(Authentication) {
            jwt("tokenX") {
                tokenX()
            }
        }
        seksjonApi(seksjonService)
    }

    @Test
    fun `PUT seksjon returnerer 401 Unauthorized hvis klient ikke er autentisert`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            client.put("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7/din-situasjon").status shouldBe Unauthorized
        }
    }

    @Test
    fun `PUT seksjon returnerer 400 Bad Request hvis søknadId ikke er en UUID`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.put("/seksjon/ikke-en-uuid/din-situasjon") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe BadRequest
            response.body() as String shouldContain "Kunne ikke parse søknadId parameter ikke-en-uuid til UUID"
        }
    }

    @Test
    fun `PUT seksjon returnerer 200 OK hvis lagring av seksjon er vellykket`() {
        every { seksjonService.lagre(any(), any(), any(), any(), any(), any()) } answers {}

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.put("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7/din-situasjon") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    setBody(
                        PutSeksjonRequestBody(
                            "{\"seksjonsvar\": true}",
                            "{\"dokumentasjonskrav\": true}",
                            "{\"pdfgrunnlag\": true}",
                        ),
                    )
                    contentType(ContentType.Application.Json)
                }

            response.status shouldBe OK
        }
    }

    @Test
    fun `PUT seksjon returnerer 200 OK hvis lagring av seksjon uten dokumentasjonskrav er vellykket`() {
        every { seksjonService.lagre(any(), any(), any(), any(), any(), any()) } answers {}

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.put("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7/din-situasjon") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    setBody(
                        PutSeksjonRequestBody(
                            seksjon = "{\"seksjonsvar\": true}",
                            pdfGrunnlag = "{\"pdfgrunnlag\": true}",
                        ),
                    )
                    contentType(ContentType.Application.Json)
                }

            response.status shouldBe OK
        }
    }

    @Test
    fun `PUT seksjon returnerer 500 Internal Server Error hvis lagring av seksjon feiler`() {
        every { seksjonService.lagre(any(), any(), any(), any(), any(), any()) } throws IllegalStateException()

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.put("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7/din-situasjon") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    setBody(
                        PutSeksjonRequestBody(
                            "{\"seksjonsvar\": true}",
                            "{\"dokumentasjonskrav\": true}",
                            "{\"pdfgrunnlag\": true}",
                        ),
                    )
                    contentType(ContentType.Application.Json)
                }

            response.status shouldBe InternalServerError
        }
    }

    @Test
    fun `GET gitt søknadId og seksjonId returnerer 401 Unauthorized hvis klient ikke er autentisert`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            client.get("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7/din-situasjon").status shouldBe Unauthorized
        }
    }

    @Test
    fun `GET gitt søknadId og seksjonId returnerer 200 OK og forventet repsons hvis kombinasjonen av soknadId og seksjonId eksisterer`() {
        every { seksjonService.hentSeksjonsvar(any(), any(), any()) } returns "{ \"seksjonId\": \"din-situasjon\" }"
        every {
            seksjonService.hentDokumentasjonskrav(
                any(),
                any(),
                any(),
            )
        } returns "{ \"dokumentasjonskrav\": \"et-dokumentasjonskrav\" }"

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7/din-situasjon") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe OK
            response.body() as String shouldBe
                """
                {
                    "seksjon": { "seksjonId": "din-situasjon" },
                    "dokumentasjonskrav": { "dokumentasjonskrav": "et-dokumentasjonskrav" }
                }
                """.trimIndent()
        }
    }

    @Test
    fun `GET gitt søknadId og seksjonId returnerer 404 Not Found hvis kombinasjonen av soknadId og seksjonId ikke eksisterer`() {
        every { seksjonService.hentSeksjonsvar(any(), any(), any()) } returns null

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7/din-situasjon") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe NotFound
        }
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun `GET gitt søknadId og seksjonId returnerer 500 Internal Server Error dersom uthenting av seksjoner feiler`() {
        every { seksjonService.hentSeksjonsvar(any(), any(), any()) } throws IllegalStateException()

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7/din-situasjon") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe InternalServerError
        }
    }

    @Test
    fun `GET gitt søknadId og seksjonId returnerer 400 Bad Request hvis søknadId ikke er en UUID`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/seksjon/ikke-en-uuid/din-situasjon") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe BadRequest
            response.body() as String shouldContain "Kunne ikke parse søknadId parameter ikke-en-uuid til UUID"
        }
    }

    @Test
    fun `GET alle seksjoner gitt søknadId returnerer 200 OK og forventet respons hvis søknadId har seksjoner`() {
        every { seksjonService.hentAlleSeksjonsvar(any(), any()) } returns
            listOf(
                Seksjon("seksjon-id", "{\"key\": \"value\"}"),
                Seksjon("seksjon-id-2", "{\"key2\": \"value2\"}"),
            )

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe OK
            with(response.body() as String) {
                this shouldContain """{"seksjonId":"seksjon-id","data":"{\"key\": \"value\"}"}"""
                this shouldContain """{"seksjonId":"seksjon-id-2","data":"{\"key2\": \"value2\"}"}"""
            }
        }
    }

    @Test
    fun `GET alle seksjoner gitt søknadId returnerer 404 Not Found hvis soknadId ikke har noen seksjoner`() {
        every { seksjonService.hentAlleSeksjonsvar(any(), any()) } returns emptyList()

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe NotFound
        }
    }

    @Test
    fun `GET alle seksjoner gitt søknadId returnerer 500 Internal Server Error hvis uthenting av seksjoner feiler`() {
        every { seksjonService.hentAlleSeksjonsvar(any(), any()) } throws IllegalStateException()

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe InternalServerError
        }
    }

    @Test
    fun `GET alle seksjoner gitt søknadId returnerer 400 Bad Request hvis søknadId ikke er en UUID`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.get("/seksjon/ikke-en-uuid") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }

            response.status shouldBe BadRequest
            response.body() as String shouldContain "Kunne ikke parse søknadId parameter ikke-en-uuid til UUID"
        }
    }

    @Test
    fun `PUT dokumentasjonskrav returnerer 200 OK hvis dokumentasjonskrav ikke er null og lagring av seksjon er vellykket`() {
        every { seksjonService.lagreDokumentasjonskrav(any(), any(), any(), any()) } returns 1

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.put("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7/din-situasjon/dokumentasjonskrav") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    setBody("{\"dokumentasjonskrav\": true}")
                    contentType(ContentType.Application.Json)
                }

            response.status shouldBe OK
        }
    }

    @Test
    fun `PUT dokumentasjonskrav returnerer 200 OK hvis dokumentasjonskrav er null og lagring av seksjon er vellykket`() {
        every { seksjonService.lagreDokumentasjonskrav(any(), any(), any(), any()) } returns 1

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.put("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7/din-situasjon/dokumentasjonskrav") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    setBody(null)
                    contentType(ContentType.Application.Json)
                }

            response.status shouldBe OK
        }
    }

    @Test
    fun `PUT dokumentasjonskrav returnerer 400 Bad Request hvis søknadId ikke er en UUID`() {
        every { seksjonService.lagreDokumentasjonskrav(any(), any(), any(), any()) } returns 1

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.put("/seksjon/ikke-en-uuid/din-situasjon/dokumentasjonskrav") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    setBody("{\"dokumentasjonskrav\": true}")
                    contentType(ContentType.Application.Json)
                }

            response.status shouldBe BadRequest
        }
    }

    @Test
    fun `PUT oppdatere dokumentasjonskrav ved ettersending returnerer 200 OK hvis med dokumentasjonskrav og seksjon er lagret OK`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.put("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7/din-situasjon/dokumentasjonskrav/ettersending") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    setBody("{\"dokumentasjonskrav\": true}")
                    contentType(ContentType.Application.Json)
                }

            response.status shouldBe OK
        }
    }

    @Test
    fun `PUT oppdatering dokumentasjonskrav ved ettersending returnerer 200 OK hvis dokumentasjonskrav er null seksjon er lagret OK`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.put("/seksjon/e857fa6d-b004-4e11-84df-ed7a17801ff7/din-situasjon/dokumentasjonskrav/ettersending") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    setBody(null)
                    contentType(ContentType.Application.Json)
                }

            response.status shouldBe OK
        }
    }

    @Test
    fun `PUT oppdatering dokumentasjonskrav ved ettersending returnerer 400 Bad Request hvis søknadId ikke er en UUID`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.put("/seksjon/ikke-en-uuid/din-situasjon/dokumentasjonskrav/ettersending") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    setBody("{\"dokumentasjonskrav\": true}")
                    contentType(ContentType.Application.Json)
                }

            response.status shouldBe BadRequest
        }
    }

    @Test
    fun `PUT oppdatering dokumentasjonskrav ved ettersending returnerer 400 Bad Request hvis ident ikke matcher ident i søknad`() {
        every { seksjonService.lagreDokumentasjonskravEttersending(any(), any(), any(), any()) } throws IllegalArgumentException()
        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            val response =
                client.put("/seksjon/ikke-en-uuid/din-situasjon/dokumentasjonskrav/ettersending") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    setBody("{\"dokumentasjonskrav\": true}")
                    contentType(ContentType.Application.Json)
                }

            response.status shouldBe BadRequest
        }
    }

    @Test
    fun `tokenX-seksjonsrutene svarer 404 for manuelt registrerte søknader`() {
        // given
        val søknadId = "e857fa6d-b004-4e11-84df-ed7a17801ff7"
        val søknadService = mockk<SøknadService>(relaxed = true)
        every { seksjonService.søknadService } returns søknadService
        every { søknadService.erManuellSøknad(any()) } returns true

        withMockAuthServerAndTestApplication(moduleFunction = testModuleFunction) {
            // when
            val hentSeksjon =
                client.get("/seksjon/$søknadId/din-situasjon") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }
            val hentAlle =
                client.get("/seksjon/$søknadId") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                }
            val lagre =
                client.put("/seksjon/$søknadId/din-situasjon") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    contentType(ContentType.Application.Json)
                    setBody("""{"seksjon": "{}", "pdfGrunnlag": "{}"}""")
                }

            // then
            hentSeksjon.status shouldBe NotFound
            hentAlle.status shouldBe NotFound
            lagre.status shouldBe NotFound
            hentSeksjon.bodyAsText() shouldBe "Fant ikke søknad $søknadId"
            hentSeksjon.bodyAsText() shouldNotContain "saksbehandler"
            verify(exactly = 0) { seksjonService.lagre(any(), any(), any(), any(), any(), any()) }
        }
    }
}
