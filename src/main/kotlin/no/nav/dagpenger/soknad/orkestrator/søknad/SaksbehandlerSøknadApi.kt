package no.nav.dagpenger.soknad.orkestrator.søknad

import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode.Companion.BadRequest
import io.ktor.http.HttpStatusCode.Companion.Conflict
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.NotFound
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.Unauthorized
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import no.dagpenger.stpeter.plugin.StPeterPlugin
import no.dagpenger.stpeter.plugin.TilgangAvvistException
import no.nav.dagpenger.soknad.orkestrator.api.auth.bearerTokenOrNull
import no.nav.dagpenger.soknad.orkestrator.api.auth.jwt
import no.nav.dagpenger.soknad.orkestrator.api.auth.navIdent
import no.nav.dagpenger.soknad.orkestrator.api.models.JournalpostAlleredeRegistrertDTO
import no.nav.dagpenger.soknad.orkestrator.api.models.ManuellSoknadDTO
import no.nav.dagpenger.soknad.orkestrator.api.models.ManuellSoknadRequestDTO
import no.nav.dagpenger.soknad.orkestrator.barn.BarnService
import no.nav.dagpenger.soknad.orkestrator.config.objectMapper
import no.nav.dagpenger.soknad.orkestrator.personalia.PersonService
import no.nav.dagpenger.soknad.orkestrator.personalia.PersonaliaDto
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.PutSeksjonRequestBody
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.SeksjonService
import no.nav.dagpenger.soknad.orkestrator.utils.validerOgFormaterSøknadIdParam
import no.nav.dagpenger.soknad.orkestrator.utils.validerSeksjonIdParam
import java.time.LocalDate

private val logg = KotlinLogging.logger {}
private val gyldigIdent = Regex("^\\d{11}$")

// Kolonnen er VARCHAR(32), og dp-behandling leser journalpostId som tall
private val gyldigJournalpostId = Regex("^\\d{1,32}$")

/**
 * Rutemaler som sendes til St. Peter som originRoute. St. Peter godtar bare ASCII i segmentene,
 * derfor `{soknadId}` og ikke `{søknadId}` som i Ktor-rutene.
 */
internal object SaksbehandlerOriginRoute {
    const val SOKNAD = "/saksbehandler/soknad"
    const val SOKNAD_ID = "/saksbehandler/soknad/{soknadId}"
    const val PROGRESS = "/saksbehandler/soknad/{soknadId}/progress"
    const val PERSONALIA = "/saksbehandler/soknad/{soknadId}/personalia"
    const val BARN = "/saksbehandler/soknad/{soknadId}/barn"
    const val SIST_OPPDATERT = "/saksbehandler/soknad/{soknadId}/sistoppdatert"
    const val SEKSJON = "/saksbehandler/seksjon/{soknadId}/{seksjonId}"
    const val SEKSJONER = "/saksbehandler/seksjon/{soknadId}"

    val alle = listOf(SOKNAD, SOKNAD_ID, PROGRESS, PERSONALIA, BARN, SIST_OPPDATERT, SEKSJON, SEKSJONER)
}

/**
 * Ruter for saksbehandlere som registrerer en papirsøknad (allerede journalført) som digital søknad.
 * Alle ruter med søknadId krever at søknaden har kilde MANUELL og at saksbehandler har tilgang til personen
 * ifølge St. Peter (Tilgangsmaskinen). Rutene bruker søknadens ident, ikke identen i tokenet, og gjenbruker
 * de vanlige tjenestene.
 *
 * Personalia og barn hentes fra PDL med maskintoken. Kontonummer hentes ikke og lagres ikke (alltid null).
 */
internal fun Application.saksbehandlerSøknadApi(
    manuellSøknadService: ManuellSøknadService,
    søknadService: SøknadService,
    seksjonService: SeksjonService,
    personService: PersonService,
    barnService: BarnService,
    stPeter: StPeterPlugin,
) {
    /**
     * Henter søknaden fra path-parameteren og sjekker at den er manuell. Kjører så [blokk] bare hvis saksbehandler
     * har tilgang til søknadens ident (fra databasen) ifølge St. Peter.
     * Svarer selv med feilstatus hvis noe ikke stemmer.
     */
    suspend fun RoutingContext.medManuellSøknad(
        originRoute: String,
        oppslagslogg: Boolean,
        blokk: suspend (Søknad) -> Unit,
    ) {
        val søknad = hentManuellSøknad(manuellSøknadService) ?: return
        medTilgangTilPerson(stPeter, søknad.ident, originRoute, oppslagslogg) {
            blokk(søknad)
        }
    }

    routing {
        authenticate("azureAd") {
            route("/saksbehandler/soknad") {
                get {
                    // Bare saksbehandlerens egne utkast. Tilgang til hver person sjekkes ikke her, men ved oppslag
                    // på søknaden, og St. Peter auditlogger da oppslaget.
                    val søknader = manuellSøknadService.hentPåbegynteOpprettetAv(call.navIdent())
                    call.respond(OK, søknader.map { it.tilDto() })
                }
                post {
                    val request =
                        try {
                            call.receive<ManuellSoknadRequestDTO>()
                        } catch (e: Exception) {
                            logg.info { "Ugyldig body for opprettelse av manuell søknad: ${e::class.simpleName}" }
                            call.respond(BadRequest, "Ugyldig body. Forventet ident, mottattDato, journalpostId og fagsakId")
                            return@post
                        }

                    valider(request)?.let { feilmelding ->
                        call.respond(BadRequest, feilmelding)
                        return@post
                    }

                    // Tilgang sjekkes på personen søknaden gjelder, aldri på saksbehandleren selv
                    medTilgangTilPerson(stPeter, request.ident, SaksbehandlerOriginRoute.SOKNAD, oppslagslogg = true) {
                        val navIdent = call.navIdent()

                        try {
                            val søknadId =
                                manuellSøknadService.opprett(
                                    ident = request.ident,
                                    mottattDato = request.mottattDato,
                                    journalpostId = request.journalpostId.trim(),
                                    fagsakId = requireNotNull(normaliserFagsakId(request.fagsakId)),
                                    opprettetAv = navIdent,
                                )
                            call.respondText(status = Created, text = søknadId.toString())
                        } catch (e: JournalpostErAlleredeKobletTilSøknad) {
                            call.respond(
                                Conflict,
                                JournalpostAlleredeRegistrertDTO(
                                    soknadId = e.søknadId,
                                    melding = "Journalposten er allerede registrert",
                                ),
                            )
                        }
                    }
                }
            }
            route("/saksbehandler/soknad/{søknadId}") {
                get {
                    medManuellSøknad(SaksbehandlerOriginRoute.SOKNAD_ID, oppslagslogg = true) { søknad ->
                        call.respond(OK, søknad.tilDto())
                    }
                }
                post {
                    medManuellSøknad(SaksbehandlerOriginRoute.SOKNAD_ID, oppslagslogg = true) { søknad ->
                        try {
                            manuellSøknadService.sendInn(søknad)
                            // St. Peter logger bare originRoute, ikke HTTP-metode. Uten persondata.
                            logg.info { "Manuell søknad ${søknad.søknadId} sendt inn av ${call.navIdent()}" }
                            call.respond(OK)
                        } catch (_: ManuellSøknadKanIkkeSendesInn) {
                            call.respond(Conflict, "Søknad ${søknad.søknadId} er ikke påbegynt og kan ikke sendes inn")
                        } catch (e: ManuellSøknadErUfullstendig) {
                            call.respond(
                                BadRequest,
                                "Søknad ${søknad.søknadId} kan ikke sendes inn før disse seksjonene er fylt ut: " +
                                    e.manglendeSeksjoner.joinToString(),
                            )
                        }
                    }
                }
                delete {
                    medManuellSøknad(SaksbehandlerOriginRoute.SOKNAD_ID, oppslagslogg = true) { søknad ->
                        if (manuellSøknadService.slett(søknad)) {
                            // St. Peter logger bare originRoute, ikke HTTP-metode. Uten persondata.
                            logg.info { "Manuell søknad ${søknad.søknadId} slettet av ${call.navIdent()}" }
                            call.respond(OK, "Søknad ${søknad.søknadId} er slettet")
                        } else {
                            call.respond(Conflict, "Søknad ${søknad.søknadId} er ikke påbegynt og kan ikke slettes")
                        }
                    }
                }
                route("/progress") {
                    get {
                        medManuellSøknad(SaksbehandlerOriginRoute.PROGRESS, oppslagslogg = false) { søknad ->
                            val progress = seksjonService.hentSeksjonIdForAlleLagredeSeksjoner(søknad.søknadId, søknad.ident)
                            call.respond(if (progress.isEmpty()) NotFound else OK, mapOf("seksjoner" to progress))
                        }
                    }
                }
                route("/personalia") {
                    get {
                        medManuellSøknad(SaksbehandlerOriginRoute.PERSONALIA, oppslagslogg = true) { søknad ->
                            call.respond(
                                PersonaliaDto(
                                    // Tokenet brukes ikke av maskintoken-provideren, men sendes med slik at
                                    // PersonService kan bruke OBO senere uten endringer her.
                                    person = personService.hentPerson(søknad.ident, call.request.jwt()),
                                    // Kontonummer for andre personer krever eget oppslag. Saksbehandler kan ikke sette det.
                                    kontonummer = null,
                                ),
                            )
                        }
                    }
                    put {
                        medManuellSøknad(SaksbehandlerOriginRoute.PERSONALIA, oppslagslogg = true) { søknad ->
                            val body = call.receive<PutSøknadPersonaliaRequestBody>()
                            // Saksbehandler skal ikke kunne sette kontonummer på en annen person. Det klienten sender, ignoreres.
                            val personalia = body.tilSøknadPersonalia(søknad.søknadId, søknad.ident).copy(kontonummer = null)
                            søknadService.lagrePersonalia(personalia)
                            call.respond(OK)
                        }
                    }
                }
                route("/barn") {
                    get {
                        medManuellSøknad(SaksbehandlerOriginRoute.BARN, oppslagslogg = true) { søknad ->
                            // Barn under 18 år på datoen papirsøknaden ble mottatt, ikke i dag
                            call.respond(barnService.hentBarn(søknad.ident, påDato = søknad.mottattDato))
                        }
                    }
                }
                route("/sistoppdatert") {
                    get {
                        medManuellSøknad(SaksbehandlerOriginRoute.SIST_OPPDATERT, oppslagslogg = false) { søknad ->
                            val sistOppdatert = søknadService.hentSistOppdatertTidspunkt(søknad.søknadId)
                            if (sistOppdatert == null) {
                                call.respond(NotFound, "Fant ikke oppdatert-tidspunkt for søknad ${søknad.søknadId}")
                            } else {
                                call.respond(OK, sistOppdatert)
                            }
                        }
                    }
                }
            }
            route("/saksbehandler/seksjon/{søknadId}/{seksjonId}") {
                put {
                    val seksjonId = validerSeksjonIdParam() ?: return@put
                    // Autosave: tilgang sjekkes, men uten oppslagslogg i St. Peter
                    medManuellSøknad(SaksbehandlerOriginRoute.SEKSJON, oppslagslogg = false) { søknad ->
                        val body = call.receive<PutSeksjonRequestBody>()
                        seksjonService.lagre(
                            søknad.søknadId,
                            søknad.ident,
                            seksjonId,
                            body.seksjon,
                            body.dokumentasjonskrav,
                            body.pdfGrunnlag,
                        )
                        call.respond(OK)
                    }
                }
                get {
                    val seksjonId = validerSeksjonIdParam() ?: return@get
                    medManuellSøknad(SaksbehandlerOriginRoute.SEKSJON, oppslagslogg = true) { søknad ->
                        val seksjonsvar = seksjonService.hentSeksjonsvar(søknad.søknadId, søknad.ident, seksjonId)
                        if (seksjonsvar == null) {
                            call.respond(NotFound, "Fant ikke seksjon med id $seksjonId for søknad ${søknad.søknadId}")
                            return@medManuellSøknad
                        }
                        val dokumentasjonskrav = seksjonService.hentDokumentasjonskrav(søknad.søknadId, søknad.ident, seksjonId)

                        call.respond(
                            OK,
                            //language=json
                            """
                            {
                                "seksjon": $seksjonsvar,
                                "dokumentasjonskrav": $dokumentasjonskrav
                            }
                            """.trimIndent(),
                        )
                    }
                }
            }
            route("/saksbehandler/seksjon/{søknadId}") {
                get {
                    medManuellSøknad(SaksbehandlerOriginRoute.SEKSJONER, oppslagslogg = true) { søknad ->
                        val seksjoner = seksjonService.hentAlleSeksjonsvar(søknad.søknadId, søknad.ident)
                        if (seksjoner.isEmpty()) {
                            call.respond(NotFound, "Fant ingen seksjoner for søknad ${søknad.søknadId}")
                        } else {
                            call.respond(OK, seksjoner)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Henter søknaden fra path-parameteren og sjekker at den er manuell.
 * Svarer selv med feilstatus og returnerer null hvis noe ikke stemmer.
 */
private suspend fun RoutingContext.hentManuellSøknad(manuellSøknadService: ManuellSøknadService): Søknad? {
    val søknadId = validerOgFormaterSøknadIdParam() ?: return null
    val søknad =
        manuellSøknadService.hent(søknadId) ?: run {
            call.respond(NotFound, "Fant ikke søknad $søknadId")
            return null
        }
    if (søknad.kilde != Kilde.MANUELL) {
        call.respond(Forbidden, "Søknad $søknadId er ikke registrert av saksbehandler")
        return null
    }
    return søknad
}

/**
 * Kjører [blokk] bare hvis saksbehandler har tilgang til personen med [ident] ifølge St. Peter.
 * Med [oppslagslogg] skriver St. Peter oppslaget til auditlogg. Avvist tilgang besvares med problem+json.
 */
private suspend fun RoutingContext.medTilgangTilPerson(
    stPeter: StPeterPlugin,
    ident: String,
    originRoute: String,
    oppslagslogg: Boolean,
    blokk: suspend () -> Unit,
) {
    val token =
        call.request.bearerTokenOrNull() ?: run {
            // Skal ikke skje etter authenticate("azureAd"), men vi sender aldri videre uten token
            call.respond(Unauthorized)
            return
        }

    // St. Peter gjør om alle RuntimeException fra blokken til TilgangAvvistException med status 500 og feilmeldingen
    // i detail. Feil fra blokken fanges derfor her og kastes videre utenfor St. Peter, slik at de håndteres som før
    // og ikke blir besvart som tilgangsfeil.
    var feilIBlokk: Throwable? = null
    val vedTilgang: suspend () -> Unit = {
        try {
            blokk()
        } catch (e: Throwable) {
            feilIBlokk = e
        }
    }

    try {
        if (oppslagslogg) {
            stPeter.vedTilgangTilPerson(ident = ident, token = token, originRoute = originRoute, vedTilgangBlock = vedTilgang)
        } else {
            stPeter.vedTilgangTilPersonUtenOppslagslogg(
                ident = ident,
                token = token,
                originRoute = originRoute,
                vedTilgangBlock = vedTilgang,
            )
        }
    } catch (e: TilgangAvvistException) {
        feilIBlokk?.let { throw it }
        call.svarTilgangAvvist(e)
        return
    }
    feilIBlokk?.let { throw it }
}

/**
 * Svarer med RFC 7807 problem+json og statuskoden fra St. Peter. StatusPages er allerede installert av
 * Rapids & Rivers uten mulighet for å legge til egne handlere, så feilen mappes her.
 */
private suspend fun ApplicationCall.svarTilgangAvvist(e: TilgangAvvistException) {
    val serverfeil = e.status.value >= 500
    // Ikke logg detail eller ident: detail kan inneholde svar fra St. Peter
    if (serverfeil) {
        logg.warn { "Kunne ikke avgjøre tilgang hos St. Peter: status=${e.status.value}, type=${e.type}, traceId=${e.traceId}" }
    } else {
        logg.info { "Tilgang avvist av St. Peter: status=${e.status.value}, type=${e.type}, traceId=${e.traceId}" }
    }

    val problem =
        buildMap<String, Any> {
            put("type", e.type.toString())
            put("title", e.title)
            put("status", e.status.value)
            // Ved serverfeil kan detail inneholde interne feilmeldinger, så den sendes ikke til klienten
            put("detail", if (serverfeil) "Kunne ikke avgjøre tilgang til personen" else e.detail)
            put("instance", e.instance.toString())
            e.traceId?.let { put("traceId", it) }
            e.kanOverstyres?.let { put("kanOverstyres", it) }
        }
    respondText(
        text = objectMapper.writeValueAsString(problem),
        contentType = ContentType.Application.ProblemJson,
        status = e.status,
    )
}

private fun valider(request: ManuellSoknadRequestDTO): String? =
    when {
        !gyldigIdent.matches(request.ident) -> "ident må være 11 siffer"
        request.mottattDato.isAfter(LocalDate.now()) -> "mottattDato kan ikke være i fremtiden"
        !gyldigJournalpostId.matches(request.journalpostId.trim()) -> "journalpostId må bare inneholde sifre"
        fagsystemFor(request.fagsakId) == null ->
            "fagsakId må være et Arena-saksnummer (heltall større enn 0) eller en sak-ID fra dp-sak (UUID)"

        else -> null
    }

private fun Søknad.tilDto() =
    ManuellSoknadDTO(
        søknadId = søknadId,
        ident = ident,
        mottattDato = requireNotNull(mottattDato) { "Manuell søknad $søknadId mangler mottattDato" },
        journalpostId = requireNotNull(journalpostId) { "Manuell søknad $søknadId mangler journalpostId" },
        fagsakId = requireNotNull(fagsakId) { "Manuell søknad $søknadId mangler fagsakId" },
        tilstand = tilstand.name,
    )
