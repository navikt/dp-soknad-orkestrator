package no.nav.dagpenger.soknad.orkestrator.søknad

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.client.call.body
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
import io.ktor.http.HttpStatusCode.Companion.Conflict
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.NotFound
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.Unauthorized
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.jwt
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import no.nav.dagpenger.soknad.orkestrator.api.auth.Auditlogg
import no.nav.dagpenger.soknad.orkestrator.api.auth.AuthFactory.azureAd
import no.nav.dagpenger.soknad.orkestrator.api.auth.AuthFactory.tokenX
import no.nav.dagpenger.soknad.orkestrator.api.auth.SaksbehandlerTilgang
import no.nav.dagpenger.soknad.orkestrator.barn.BarnService
import no.nav.dagpenger.soknad.orkestrator.config.objectMapper
import no.nav.dagpenger.soknad.orkestrator.personalia.PersonDto
import no.nav.dagpenger.soknad.orkestrator.personalia.PersonService
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.SeksjonService
import no.nav.dagpenger.soknad.orkestrator.utils.TestApplication.testAzureADToken
import no.nav.dagpenger.soknad.orkestrator.utils.TestApplication.testTokenXToken
import no.nav.dagpenger.soknad.orkestrator.utils.TestApplication.withMockAuthServerAndTestApplication
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.UUID

class SaksbehandlerSøknadApiTest {
    private val manuellSøknadService = mockk<ManuellSøknadService>(relaxed = true)
    private val søknadService = mockk<SøknadService>(relaxed = true)
    private val seksjonService = mockk<SeksjonService>(relaxed = true)
    private val personService = mockk<PersonService>(relaxed = true)
    private val barnService = mockk<BarnService>(relaxed = true)
    private val auditlogg = mockk<Auditlogg>(relaxed = true)
    private val ident = "12345678910"
    private val journalpostId = "598116231"
    private val mottattDato = LocalDate.of(2026, 1, 15)

    private fun testModule(tilgang: SaksbehandlerTilgang = SaksbehandlerTilgang(clusterName = "dev-gcp")): Application.() -> Unit =
        {
            install(Authentication) {
                jwt("azureAd") {
                    azureAd()
                }
                jwt("tokenX") {
                    tokenX()
                }
            }
            saksbehandlerSøknadApi(
                manuellSøknadService = manuellSøknadService,
                søknadService = søknadService,
                seksjonService = seksjonService,
                personService = personService,
                barnService = barnService,
                tilgang = tilgang,
                auditlogg = auditlogg,
            )
        }

    @BeforeEach
    fun setup() {
        System.setProperty("Grupper.saksbehandler", "saksbehandler")
    }

    private fun manuellSøknad(
        kilde: Kilde = Kilde.MANUELL,
        tilstand: Tilstand = Tilstand.PÅBEGYNT,
    ) = Søknad(
        ident = ident,
        tilstand = tilstand,
        journalpostId = journalpostId,
        kilde = kilde,
        opprettetAv = "123",
        mottattDato = mottattDato,
    )

    private fun opprettBody(
        ident: String = this.ident,
        mottattDato: String = this.mottattDato.toString(),
        journalpostId: String = this.journalpostId,
    ) = mapOf("ident" to ident, "mottattDato" to mottattDato, "journalpostId" to journalpostId)

    @Test
    fun `POST saksbehandler-søknad returnerer 401 uten token`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad") {
                    contentType(Json)
                    setBody(opprettBody())
                }

            // then
            response.status shouldBe Unauthorized
        }
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 401 med tokenX-token`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $testTokenXToken")
                    contentType(Json)
                    setBody(opprettBody())
                }

            // then
            response.status shouldBe Unauthorized
        }
    }

    @Test
    fun `POST saksbehandler-søknad oppretter manuell søknad og returnerer 201 med søknadId`() {
        // given
        val søknadId = UUID.randomUUID()
        every { manuellSøknadService.opprett(ident, mottattDato, journalpostId, "123") } returns søknadId

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                    contentType(Json)
                    setBody(opprettBody())
                }

            // then
            response.status shouldBe Created
            response.body<String>() shouldBe søknadId.toString()
            verify { auditlogg.logg("123", ident, any()) }
        }
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 409 når journalposten allerede er koblet til en søknad`() {
        // given
        every { manuellSøknadService.opprett(any(), any(), any(), any()) } throws
            JournalpostErAlleredeKobletTilSøknad(journalpostId)

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                    contentType(Json)
                    setBody(opprettBody())
                }

            // then
            response.status shouldBe Conflict
        }
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 400 når ident ikke er 11 siffer`() {
        forventBadRequest(opprettBody(ident = "1234"))
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 400 når mottattDato er i fremtiden`() {
        forventBadRequest(opprettBody(mottattDato = LocalDate.now().plusDays(1).toString()))
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 400 når journalpostId er tom`() {
        forventBadRequest(opprettBody(journalpostId = "  "))
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 400 når mottattDato ikke er en dato`() {
        forventBadRequest(opprettBody(mottattDato = "ikke-en-dato"))
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 403 når tilgangskontrollen avviser`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModule(SaksbehandlerTilgang(clusterName = "prod-gcp"))) {
            // when
            val response =
                client.post("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                    contentType(Json)
                    setBody(opprettBody())
                }

            // then
            response.status shouldBe Forbidden
            verify(exactly = 0) { manuellSøknadService.opprett(any(), any(), any(), any()) }
        }
    }

    private fun forventBadRequest(body: Map<String, String>) {
        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                    contentType(Json)
                    setBody(body)
                }

            // then
            response.status shouldBe BadRequest
            verify(exactly = 0) { manuellSøknadService.opprett(any(), any(), any(), any()) }
        }
    }

    @Test
    fun `GET saksbehandler-søknad returnerer hvem søknaden gjelder`() {
        // given
        val søknad = manuellSøknad()
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.get("/saksbehandler/soknad/${søknad.søknadId}") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            response.status shouldBe OK
            val json = objectMapper.readTree(response.bodyAsText())
            json["søknadId"].asString() shouldBe søknad.søknadId.toString()
            json["ident"].asString() shouldBe ident
            json["mottattDato"].asString() shouldBe "2026-01-15"
            json["journalpostId"].asString() shouldBe journalpostId
            json["tilstand"].asString() shouldBe "PÅBEGYNT"
        }
    }

    @Test
    fun `GET saksbehandler-søknad returnerer 404 når søknaden ikke finnes`() {
        // given
        every { manuellSøknadService.hent(any()) } returns null

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.get("/saksbehandler/soknad/${UUID.randomUUID()}") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            response.status shouldBe NotFound
        }
    }

    @Test
    fun `saksbehandlerruter avviser søknader med kilde DIGITAL`() {
        // given
        val søknad = manuellSøknad(kilde = Kilde.DIGITAL)
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val get =
                client.get("/saksbehandler/soknad/${søknad.søknadId}") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }
            val sendInn =
                client.post("/saksbehandler/soknad/${søknad.søknadId}") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }
            val slett =
                client.delete("/saksbehandler/soknad/${søknad.søknadId}") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }
            val seksjon =
                client.get("/saksbehandler/seksjon/${søknad.søknadId}/din-situasjon") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }
            val personalia =
                client.get("/saksbehandler/soknad/${søknad.søknadId}/personalia") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            get.status shouldBe Forbidden
            sendInn.status shouldBe Forbidden
            slett.status shouldBe Forbidden
            seksjon.status shouldBe Forbidden
            personalia.status shouldBe Forbidden
            verify(exactly = 0) { manuellSøknadService.sendInn(any()) }
            verify(exactly = 0) { manuellSøknadService.slett(any()) }
            verify(exactly = 0) { seksjonService.hentSeksjonsvar(any(), any(), any()) }
        }
    }

    @Test
    fun `POST saksbehandler-søknad med søknadId sender inn manuell søknad`() {
        // given
        val søknad = manuellSøknad()
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad/${søknad.søknadId}") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            response.status shouldBe OK
            verify(exactly = 1) { manuellSøknadService.sendInn(søknad) }
            verify(exactly = 0) { søknadService.sendInn(any(), any()) }
        }
    }

    @Test
    fun `POST saksbehandler-søknad med søknadId returnerer 409 når søknaden allerede er sendt inn`() {
        // given
        val søknad = manuellSøknad(tilstand = Tilstand.JOURNALFØRT)
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad
        every { manuellSøknadService.sendInn(søknad) } throws
            ManuellSøknadKanIkkeSendesInn(søknad.søknadId, Tilstand.JOURNALFØRT)

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad/${søknad.søknadId}") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            response.status shouldBe Conflict
        }
    }

    @Test
    fun `PUT saksbehandler-seksjon lagrer seksjon med søknadens ident`() {
        // given
        val søknad = manuellSøknad()
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.put("/saksbehandler/seksjon/${søknad.søknadId}/din-situasjon") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                    contentType(Json)
                    setBody(mapOf("seksjon" to "{}", "pdfGrunnlag" to "{}"))
                }

            // then
            response.status shouldBe OK
            verify { seksjonService.lagre(søknad.søknadId, ident, "din-situasjon", "{}", null, "{}") }
        }
    }

    @Test
    fun `PUT saksbehandler-personalia lagrer personalia med søknadens ident`() {
        // given
        val søknad = manuellSøknad()
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad
        val lagret = slot<SøknadPersonalia>()

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.put("/saksbehandler/soknad/${søknad.søknadId}/personalia") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                    contentType(Json)
                    setBody(PutSøknadPersonaliaRequestBody(fornavn = "fornavn", etternavn = "etternavn", alder = "26"))
                }

            // then
            response.status shouldBe OK
            verify { søknadService.lagrePersonalia(capture(lagret)) }
            lagret.captured.søknadId shouldBe søknad.søknadId
            lagret.captured.ident shouldBe ident
        }
    }

    @Test
    fun `GET saksbehandler-personalia slår opp søknadens ident og returnerer kontonummer null`() {
        // given
        val søknad = manuellSøknad()
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad
        coEvery { personService.hentPerson(ident, any()) } returns
            PersonDto(
                fornavn = "Ola",
                mellomnavn = "",
                etternavn = "Nordmann",
                fodselsDato = LocalDate.of(1990, 1, 1),
                alder = 36L,
                ident = ident,
                postAdresse = null,
                folkeregistrertAdresse = null,
            )

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.get("/saksbehandler/soknad/${søknad.søknadId}/personalia") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            response.status shouldBe OK
            val json = objectMapper.readTree(response.bodyAsText())
            json["person"]["fornavn"].asString() shouldBe "Ola"
            json["kontonummer"].isNull shouldBe true
        }
    }

    @Test
    fun `GET saksbehandler-barn slår opp barn for søknadens ident`() {
        // given
        val søknad = manuellSøknad()
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad
        coEvery { barnService.hentBarn(any()) } returns emptyList()

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.get("/saksbehandler/soknad/${søknad.søknadId}/barn") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            response.status shouldBe OK
            response.bodyAsText() shouldContain "["
            coVerify { barnService.hentBarn(ident) }
        }
    }
}
