package no.nav.dagpenger.soknad.orkestrator.søknad

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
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
import io.ktor.http.ContentType.Application.ProblemJson
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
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
import kotlinx.coroutines.runBlocking
import no.dagpenger.stpeter.plugin.StPeterConfig
import no.dagpenger.stpeter.plugin.StPeterPlugin
import no.dagpenger.stpeter.plugin.TilgangAvvistException
import no.nav.dagpenger.soknad.orkestrator.api.auth.AuthFactory.azureAd
import no.nav.dagpenger.soknad.orkestrator.api.auth.AuthFactory.tokenX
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
import java.net.URI
import java.time.LocalDate
import java.util.UUID

class SaksbehandlerSøknadApiTest {
    private val manuellSøknadService = mockk<ManuellSøknadService>(relaxed = true)
    private val søknadService = mockk<SøknadService>(relaxed = true)
    private val seksjonService = mockk<SeksjonService>(relaxed = true)
    private val personService = mockk<PersonService>(relaxed = true)
    private val barnService = mockk<BarnService>(relaxed = true)
    private val stPeter = mockk<StPeterPlugin>(relaxed = true)
    private val ident = "12345678910"
    private val journalpostId = "598116231"
    private val mottattDato = LocalDate.of(2026, 1, 15)
    private val fagsakId = "123456789"

    private fun testModule(): Application.() -> Unit =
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
                stPeter = stPeter,
            )
        }

    @BeforeEach
    fun setup() {
        System.setProperty("Grupper.saksbehandler", "saksbehandler")
        coEvery { stPeter.vedTilgangTilPerson(any(), any(), any(), any()) } coAnswers { arg<suspend () -> Unit>(3).invoke() }
        coEvery { stPeter.vedTilgangTilPersonUtenOppslagslogg(any(), any(), any(), any()) } coAnswers {
            arg<suspend () -> Unit>(3).invoke()
        }
    }

    private fun stPeterAvviser() {
        val avvist =
            TilgangAvvistException(
                title = "Ingen tilgang",
                status = HttpStatusCode.Forbidden,
                type = URI("urn:error:forbidden"),
                detail = "Saksbehandler har ikke tilgang til personen",
                instance = URI("/api/v1/person"),
                traceId = "trace-123",
            )
        coEvery { stPeter.vedTilgangTilPerson(any(), any(), any(), any()) } throws avvist
        coEvery { stPeter.vedTilgangTilPersonUtenOppslagslogg(any(), any(), any(), any()) } throws avvist
    }

    private fun manuellSøknad(
        kilde: Kilde = Kilde.MANUELL,
        tilstand: Tilstand = Tilstand.PÅBEGYNT,
        ident: String = this.ident,
    ) = Søknad(
        ident = ident,
        tilstand = tilstand,
        journalpostId = journalpostId,
        kilde = kilde,
        opprettetAv = "123",
        mottattDato = mottattDato,
        fagsakId = fagsakId,
    )

    private fun opprettBody(
        ident: String = this.ident,
        mottattDato: String = this.mottattDato.toString(),
        journalpostId: String = this.journalpostId,
        fagsakId: Any? = this.fagsakId,
    ): Map<String, Any?> = mapOf("ident" to ident, "mottattDato" to mottattDato, "journalpostId" to journalpostId, "fagsakId" to fagsakId)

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
    fun `POST saksbehandler-søknad returnerer 401 når tokenet mangler saksbehandlergruppe`() {
        // given
        val token = testAzureADToken(claims = mapOf("NAVident" to "123", "groups" to listOf("en-annen-gruppe")))

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(Json)
                    setBody(opprettBody())
                }

            // then
            response.status shouldBe Unauthorized
            verify(exactly = 0) { manuellSøknadService.opprett(any(), any(), any(), any(), any()) }
        }
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 401 når tokenet mangler groups-claim`() {
        // given
        val token = testAzureADToken(claims = mapOf("NAVident" to "123"))

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(Json)
                    setBody(opprettBody())
                }

            // then
            response.status shouldBe Unauthorized
        }
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 401 når tokenet mangler NAVident`() {
        // given
        val token = testAzureADToken(claims = mapOf("groups" to listOf("saksbehandler")))

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(Json)
                    setBody(opprettBody())
                }

            // then
            response.status shouldBe Unauthorized
            verify(exactly = 0) { manuellSøknadService.opprett(any(), any(), any(), any(), any()) }
        }
    }

    @Test
    fun `GET saksbehandler-søknad uten søknadId returnerer 401 når tokenet mangler NAVident`() {
        // given
        val token = testAzureADToken(claims = mapOf("groups" to listOf("saksbehandler")))

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.get("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                }

            // then
            response.status shouldBe Unauthorized
            verify(exactly = 0) { manuellSøknadService.hentPåbegynteOpprettetAv(any()) }
        }
    }

    @Test
    fun `POST saksbehandler-søknad oppretter manuell søknad og returnerer 201 med søknadId`() {
        // given
        val søknadId = UUID.randomUUID()
        every { manuellSøknadService.opprett(ident, mottattDato, journalpostId, fagsakId, "123") } returns søknadId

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
            verify { manuellSøknadService.opprett(ident, any(), any(), any(), "123") }
        }
    }

    @Test
    fun `POST saksbehandler-søknad sjekker tilgang på personen i requesten, ikke på saksbehandleren`() {
        // given
        val søknadId = UUID.randomUUID()
        every { manuellSøknadService.opprett(ident, mottattDato, journalpostId, fagsakId, "123") } returns søknadId

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            client.post("/saksbehandler/soknad") {
                header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                contentType(Json)
                setBody(opprettBody())
            }

            // then
            coVerify {
                stPeter.vedTilgangTilPerson(ident = ident, token = any(), originRoute = any(), vedTilgangBlock = any())
            }
            coVerify(exactly = 0) { stPeter.vedTilgangTilPerson(ident = "123", any(), any(), any()) }
        }
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 409 med eksisterende søknadId når journalposten allerede er registrert`() {
        // given
        val eksisterendeSøknadId = UUID.randomUUID()
        every { manuellSøknadService.opprett(any(), any(), any(), any(), any()) } throws
            JournalpostErAlleredeKobletTilSøknad(journalpostId, eksisterendeSøknadId)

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
            response.contentType()?.withoutParameters() shouldBe Json
            val json = objectMapper.readTree(response.bodyAsText())
            json["soknadId"].asString() shouldBe eksisterendeSøknadId.toString()
            json["melding"].asString() shouldBe "Journalposten er allerede registrert"
        }
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 409 med soknadId null når journalposten er koblet til en digital søknad`() {
        // given
        every { manuellSøknadService.opprett(any(), any(), any(), any(), any()) } throws
            JournalpostErAlleredeKobletTilSøknad(journalpostId, null)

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
            val json = objectMapper.readTree(response.bodyAsText())
            json["soknadId"].isNull shouldBe true
            json["melding"].asString() shouldBe "Journalposten er allerede registrert"
        }
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 400 når fagsakId ikke er større enn 0`() {
        forventBadRequest(opprettBody(fagsakId = "0"))
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 400 når fagsakId har ledende nuller`() {
        forventBadRequest(opprettBody(fagsakId = "007"))
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 400 når fagsakId er større enn Int MAX_VALUE`() {
        forventBadRequest(opprettBody(fagsakId = "2147483648"))
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 400 når fagsakId er tom`() {
        forventBadRequest(opprettBody(fagsakId = ""))
    }

    @Test
    fun `POST saksbehandler-søknad godtar Arena-fagsakId lik Int MAX_VALUE`() {
        forventOpprettetMedFagsakId(fagsakId = "2147483647", lagretFagsakId = "2147483647")
    }

    @Test
    fun `POST saksbehandler-søknad godtar fagsakId fra dp-sak og lagrer UUID med små bokstaver`() {
        val fagsakId = UUID.randomUUID().toString()
        forventOpprettetMedFagsakId(fagsakId = " ${fagsakId.uppercase()} ", lagretFagsakId = fagsakId)
    }

    private fun forventOpprettetMedFagsakId(
        fagsakId: String,
        lagretFagsakId: String,
    ) {
        // given
        val søknadId = UUID.randomUUID()
        every { manuellSøknadService.opprett(any(), any(), any(), any(), any()) } returns søknadId

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                    contentType(Json)
                    setBody(opprettBody(fagsakId = fagsakId))
                }

            // then
            response.status shouldBe Created
            verify { manuellSøknadService.opprett(ident, mottattDato, journalpostId, lagretFagsakId, "123") }
        }
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 400 når fagsakId mangler`() {
        forventBadRequest(opprettBody(fagsakId = null))
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 400 når fagsakId verken er et heltall eller en UUID`() {
        forventBadRequest(opprettBody(fagsakId = "abc"))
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
        forventBadRequest(opprettBody(journalpostId = "  "), "journalpostId må bare inneholde sifre")
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 400 når journalpostId inneholder en bokstav`() {
        forventBadRequest(opprettBody(journalpostId = "59811623l"), "journalpostId må bare inneholde sifre")
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 400 når journalpostId er lengre enn 32 tegn`() {
        forventBadRequest(opprettBody(journalpostId = "1".repeat(33)), "journalpostId må bare inneholde sifre")
    }

    @Test
    fun `POST saksbehandler-søknad godtar journalpostId på 32 sifre`() {
        // given
        val langJournalpostId = "1".repeat(32)
        every { manuellSøknadService.opprett(ident, mottattDato, langJournalpostId, fagsakId, "123") } returns UUID.randomUUID()

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                    contentType(Json)
                    setBody(opprettBody(journalpostId = langJournalpostId))
                }

            // then
            response.status shouldBe Created
        }
    }

    @Test
    fun `POST saksbehandler-søknad trimmer journalpostId før lagring`() {
        // given
        every { manuellSøknadService.opprett(ident, mottattDato, journalpostId, fagsakId, "123") } returns UUID.randomUUID()

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                    contentType(Json)
                    setBody(opprettBody(journalpostId = " $journalpostId "))
                }

            // then
            response.status shouldBe Created
            verify { manuellSøknadService.opprett(ident, mottattDato, journalpostId, fagsakId, "123") }
        }
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 400 når mottattDato ikke er en dato`() {
        forventBadRequest(opprettBody(mottattDato = "ikke-en-dato"))
    }

    @Test
    fun `POST saksbehandler-søknad returnerer 403 som problem+json og oppretter ingenting når St Peter avviser`() {
        // given
        stPeterAvviser()

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                    contentType(Json)
                    setBody(opprettBody())
                }

            // then
            response.status shouldBe Forbidden
            response.contentType()?.withoutParameters() shouldBe ProblemJson
            val json = objectMapper.readTree(response.bodyAsText())
            json["status"].asInt() shouldBe 403
            json["title"].asString() shouldBe "Ingen tilgang"
            json["traceId"].asString() shouldBe "trace-123"
            verify(exactly = 0) { manuellSøknadService.opprett(any(), any(), any(), any(), any()) }
        }
    }

    private fun forventBadRequest(
        body: Map<String, Any?>,
        forventetMelding: String? = null,
    ) {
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
            forventetMelding?.let { response.bodyAsText() shouldBe it }
            verify(exactly = 0) { manuellSøknadService.opprett(any(), any(), any(), any(), any()) }
            coVerify(exactly = 0) { stPeter.vedTilgangTilPerson(any(), any(), any(), any()) }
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
            json["fagsakId"].asString() shouldBe fagsakId
            json["tilstand"].asString() shouldBe "PÅBEGYNT"
        }
    }

    @Test
    fun `GET saksbehandler-søknad uten søknadId returnerer saksbehandlers påbegynte manuelle søknader`() {
        // given
        val annenIdent = "10987654321"
        val nyeste = manuellSøknad()
        val eldste = Søknad(ident = annenIdent, journalpostId = "1", kilde = Kilde.MANUELL, mottattDato = mottattDato, fagsakId = "1")
        every { manuellSøknadService.hentPåbegynteOpprettetAv("123") } returns listOf(nyeste, eldste)

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.get("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            response.status shouldBe OK
            val json = objectMapper.readTree(response.bodyAsText())
            json.size() shouldBe 2
            json[0]["søknadId"].asString() shouldBe nyeste.søknadId.toString()
            json[0]["ident"].asString() shouldBe ident
            json[0]["mottattDato"].asString() shouldBe "2026-01-15"
            json[0]["journalpostId"].asString() shouldBe journalpostId
            json[0]["fagsakId"].asString() shouldBe fagsakId
            json[0]["tilstand"].asString() shouldBe "PÅBEGYNT"
            json[1]["søknadId"].asString() shouldBe eldste.søknadId.toString()
            coVerify(exactly = 0) { stPeter.vedTilgangTilPerson(any(), any(), any(), any()) }
            coVerify(exactly = 0) { stPeter.vedTilgangTilPersonUtenOppslagslogg(any(), any(), any(), any()) }
        }
    }

    @Test
    fun `GET saksbehandler-søknad uten søknadId returnerer tom liste når saksbehandler ikke har utkast`() {
        // given
        every { manuellSøknadService.hentPåbegynteOpprettetAv(any()) } returns emptyList()

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.get("/saksbehandler/soknad") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            response.status shouldBe OK
            response.bodyAsText() shouldBe "[]"
        }
    }

    @Test
    fun `GET saksbehandler-søknad uten søknadId returnerer 401 uten token`() {
        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response = client.get("/saksbehandler/soknad")

            // then
            response.status shouldBe Unauthorized
        }
    }

    @Test
    fun `GET saksbehandler-søknad sjekker tilgang på søknadens ident fra databasen med oppslagslogg`() {
        // given
        val identIDatabasen = "10987654321"
        val søknad = manuellSøknad(ident = identIDatabasen)
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.get("/saksbehandler/soknad/${søknad.søknadId}") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            response.status shouldBe OK
            coVerify(exactly = 1) {
                stPeter.vedTilgangTilPerson(
                    ident = identIDatabasen,
                    token = testAzureADToken,
                    originRoute = "/saksbehandler/soknad/{soknadId}",
                    vedTilgangBlock = any(),
                )
            }
            coVerify(exactly = 0) { stPeter.vedTilgangTilPersonUtenOppslagslogg(any(), any(), any(), any()) }
        }
    }

    @Test
    fun `GET saksbehandler-søknad returnerer 403 uten søknadsdata når St Peter avviser`() {
        // given
        val søknad = manuellSøknad()
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad
        stPeterAvviser()

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.get("/saksbehandler/soknad/${søknad.søknadId}") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            response.status shouldBe Forbidden
            val body = response.bodyAsText()
            body.contains(søknad.søknadId.toString()) shouldBe false
            body.contains(ident) shouldBe false
            body.contains(journalpostId) shouldBe false
        }
    }

    @Test
    fun `GET saksbehandler-progress sjekker tilgang uten oppslagslogg`() {
        // given
        val søknad = manuellSøknad()
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad
        every { seksjonService.hentSeksjonIdForAlleLagredeSeksjoner(søknad.søknadId, ident) } returns listOf("din-situasjon")

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.get("/saksbehandler/soknad/${søknad.søknadId}/progress") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            response.status shouldBe OK
            coVerify(exactly = 1) {
                stPeter.vedTilgangTilPersonUtenOppslagslogg(ident, testAzureADToken, "/saksbehandler/soknad/{soknadId}/progress", any())
            }
            coVerify(exactly = 0) { stPeter.vedTilgangTilPerson(any(), any(), any(), any()) }
        }
    }

    @Test
    fun `feil i rutens egen logikk besvares ikke som tilgangsfeil selv om St Peter pakker dem inn`() {
        // given: St. Peter gjør om RuntimeException fra blokken til TilgangAvvistException med status 500
        val søknad = manuellSøknad()
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad
        coEvery { stPeter.vedTilgangTilPersonUtenOppslagslogg(any(), any(), any(), any()) } coAnswers {
            try {
                arg<suspend () -> Unit>(3).invoke()
            } catch (e: RuntimeException) {
                throw TilgangAvvistException(
                    title = "En ukjent feil oppstod ved evaluering av tilgang",
                    status = HttpStatusCode.InternalServerError,
                    type = URI("urn:error:unknown"),
                    detail = "Ukjent feil ved kontakt med StPeter: ${e.message}",
                    instance = URI("/api/v1/person"),
                )
            }
        }

        every { seksjonService.lagre(any(), any(), any(), any(), any(), any()) } throws IllegalStateException("databasefeil")

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.put("/saksbehandler/seksjon/${søknad.søknadId}/din-situasjon") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                    contentType(Json)
                    setBody(mapOf("seksjon" to "{}", "pdfGrunnlag" to "{}"))
                }

            // then: den opprinnelige feilen går til Ktors vanlige feilhåndtering, ikke til svaret for avvist tilgang
            response.status shouldBe HttpStatusCode.InternalServerError
            response.contentType()?.withoutParameters() shouldNotBe ProblemJson
        }
    }

    @Test
    fun `alle originRoutes er gyldige rutemaler for St Peter`() {
        // given: ekte plugin med konfig som peker mot en port uten tjeneste. Ugyldig originRoute avvises med
        // IllegalArgumentException før noe kall gjøres. Gyldig originRoute går videre og feiler først på OBO-bytte.
        val ekteStPeter =
            StPeterPlugin(
                StPeterConfig(
                    appName = "dp-soknad-orkestrator",
                    url = "http://localhost:1",
                    scope = "api://test.teamdagpenger.dp-stpeter/.default",
                    clientId = "client-id",
                    clientSecret = "client-secret",
                    jwk = "{}",
                    wellKnownUrl = "http://localhost:1/.well-known",
                    tokenEndpoint = "http://localhost:1/token",
                ),
            )

        fun avvistSomUgyldigRutemal(originRoute: String): Boolean {
            val feil =
                runCatching {
                    runBlocking { ekteStPeter.vedTilgangTilPerson(ident = ident, token = "token", originRoute = originRoute) {} }
                }.exceptionOrNull()
            return feil is IllegalArgumentException && feil.message.orEmpty().contains("originRoute")
        }

        // when / then
        avvistSomUgyldigRutemal("/saksbehandler/soknad/{søknadId}") shouldBe true
        SaksbehandlerOriginRoute.alle.forEach { originRoute ->
            withClue(originRoute) { avvistSomUgyldigRutemal(originRoute) shouldBe false }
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
    fun `POST saksbehandler-søknad med søknadId returnerer 400 med manglende seksjoner når søknaden er ufullstendig`() {
        // given
        val søknad = manuellSøknad()
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad
        every { manuellSøknadService.sendInn(søknad) } throws
            ManuellSøknadErUfullstendig(søknad.søknadId, listOf("personalia", "egen-naring", "barnetillegg"))

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.post("/saksbehandler/soknad/${søknad.søknadId}") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            response.status shouldBe BadRequest
            response.bodyAsText() shouldContain "personalia, egen-naring, barnetillegg"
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
    fun `PUT saksbehandler-personalia lagrer alltid kontonummer null selv om klienten sender kontonummer`() {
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
                    setBody(
                        PutSøknadPersonaliaRequestBody(
                            fornavn = "fornavn",
                            etternavn = "etternavn",
                            alder = "26",
                            kontonummer = "12345678903",
                        ),
                    )
                }

            // then
            response.status shouldBe OK
            verify { søknadService.lagrePersonalia(capture(lagret)) }
            lagret.captured.kontonummer shouldBe null
            lagret.captured.fornavn shouldBe "fornavn"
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
    fun `GET saksbehandler-barn slår opp barn for søknadens ident på mottatt dato`() {
        // given
        val søknad = manuellSøknad()
        every { manuellSøknadService.hent(søknad.søknadId) } returns søknad
        coEvery { barnService.hentBarn(any(), any()) } returns emptyList()

        withMockAuthServerAndTestApplication(moduleFunction = testModule()) {
            // when
            val response =
                client.get("/saksbehandler/soknad/${søknad.søknadId}/barn") {
                    header(HttpHeaders.Authorization, "Bearer $testAzureADToken")
                }

            // then
            response.status shouldBe OK
            response.bodyAsText() shouldContain "["
            coVerify { barnService.hentBarn(ident, mottattDato) }
        }
    }
}
