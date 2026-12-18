package no.nav.dagpenger.soknad.orkestrator.søknad

import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.http.HttpStatusCode.Companion.BadRequest
import io.ktor.http.HttpStatusCode.Companion.Conflict
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.NotFound
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.server.application.Application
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
import no.nav.dagpenger.soknad.orkestrator.api.auth.Auditlogg
import no.nav.dagpenger.soknad.orkestrator.api.auth.SaksbehandlerTilgang
import no.nav.dagpenger.soknad.orkestrator.api.auth.jwt
import no.nav.dagpenger.soknad.orkestrator.api.auth.navIdent
import no.nav.dagpenger.soknad.orkestrator.api.models.JournalpostAlleredeRegistrertDTO
import no.nav.dagpenger.soknad.orkestrator.api.models.ManuellSoknadDTO
import no.nav.dagpenger.soknad.orkestrator.api.models.ManuellSoknadRequestDTO
import no.nav.dagpenger.soknad.orkestrator.barn.BarnService
import no.nav.dagpenger.soknad.orkestrator.personalia.PersonService
import no.nav.dagpenger.soknad.orkestrator.personalia.PersonaliaDto
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.PutSeksjonRequestBody
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.SeksjonService
import no.nav.dagpenger.soknad.orkestrator.utils.validerOgFormaterSøknadIdParam
import no.nav.dagpenger.soknad.orkestrator.utils.validerSeksjonIdParam
import java.time.LocalDate

private val logg = KotlinLogging.logger {}
private val gyldigIdent = Regex("^\\d{11}$")

/**
 * Ruter for saksbehandlere som registrerer en papirsøknad (allerede journalført) som digital søknad.
 * Alle ruter med søknadId krever at søknaden har kilde MANUELL og at saksbehandler har tilgang til personen.
 * Rutene bruker søknadens ident, ikke identen i tokenet, og gjenbruker de vanlige tjenestene.
 *
 * Personalia og barn hentes fra PDL med maskintoken. Kontonummer hentes ikke og lagres ikke (alltid null).
 */
internal fun Application.saksbehandlerSøknadApi(
    manuellSøknadService: ManuellSøknadService,
    søknadService: SøknadService,
    seksjonService: SeksjonService,
    personService: PersonService,
    barnService: BarnService,
    tilgang: SaksbehandlerTilgang,
    auditlogg: Auditlogg,
) {
    suspend fun RoutingContext.manuellSøknadMedTilgang(handling: String): Søknad? =
        hentManuellSøknadMedTilgang(manuellSøknadService, tilgang, auditlogg, handling)

    routing {
        authenticate("azureAd") {
            route("/saksbehandler/soknad") {
                get {
                    // Bare saksbehandlerens egne utkast. Tilgang til hver person sjekkes ikke her, men ved oppslag
                    // på søknaden. Lista viser ident, så hvert oppslag auditlogges.
                    val navIdent = call.navIdent()
                    val søknader = manuellSøknadService.hentPåbegynteOpprettetAv(navIdent)
                    søknader.map { it.ident }.distinct().forEach { ident ->
                        auditlogg.logg(navIdent, ident, "list egne påbegynte manuelle søknader")
                    }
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

                    if (!tilgang.sjekkTilgang(call, request.ident)) {
                        call.respond(Forbidden)
                        return@post
                    }
                    val navIdent = call.navIdent()
                    auditlogg.logg(navIdent, request.ident, "opprett manuell søknad")

                    val søknadId =
                        try {
                            manuellSøknadService.opprett(
                                ident = request.ident,
                                mottattDato = request.mottattDato,
                                journalpostId = request.journalpostId.trim(),
                                fagsakId = requireNotNull(normaliserFagsakId(request.fagsakId)),
                                opprettetAv = navIdent,
                            )
                        } catch (e: JournalpostErAlleredeKobletTilSøknad) {
                            call.respond(
                                Conflict,
                                JournalpostAlleredeRegistrertDTO(
                                    soknadId = e.søknadId,
                                    melding = "Journalposten er allerede registrert",
                                ),
                            )
                            return@post
                        }

                    call.respondText(status = Created, text = søknadId.toString())
                }
            }
            route("/saksbehandler/soknad/{søknadId}") {
                get {
                    val søknad = manuellSøknadMedTilgang("hent manuell søknad") ?: return@get
                    call.respond(OK, søknad.tilDto())
                }
                post {
                    val søknad = manuellSøknadMedTilgang("send inn manuell søknad") ?: return@post
                    try {
                        manuellSøknadService.sendInn(søknad)
                    } catch (_: ManuellSøknadKanIkkeSendesInn) {
                        call.respond(Conflict, "Søknad ${søknad.søknadId} er ikke påbegynt og kan ikke sendes inn")
                        return@post
                    } catch (e: ManuellSøknadErUfullstendig) {
                        call.respond(
                            BadRequest,
                            "Søknad ${søknad.søknadId} kan ikke sendes inn før disse seksjonene er fylt ut: " +
                                e.manglendeSeksjoner.joinToString(),
                        )
                        return@post
                    }
                    call.respond(OK)
                }
                delete {
                    val søknad = manuellSøknadMedTilgang("slett manuell søknad") ?: return@delete
                    if (!manuellSøknadService.slett(søknad)) {
                        call.respond(Conflict, "Søknad ${søknad.søknadId} er ikke påbegynt og kan ikke slettes")
                        return@delete
                    }
                    call.respond(OK, "Søknad ${søknad.søknadId} er slettet")
                }
                route("/progress") {
                    get {
                        val søknad = manuellSøknadMedTilgang("hent framdrift") ?: return@get
                        val progress = seksjonService.hentSeksjonIdForAlleLagredeSeksjoner(søknad.søknadId, søknad.ident)
                        if (progress.isEmpty()) {
                            call.respond(NotFound, mapOf("seksjoner" to progress))
                            return@get
                        }
                        call.respond(OK, mapOf("seksjoner" to progress))
                    }
                }
                route("/personalia") {
                    get {
                        val søknad = manuellSøknadMedTilgang("hent personalia") ?: return@get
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
                    put {
                        val søknad = manuellSøknadMedTilgang("lagre personalia") ?: return@put
                        val body = call.receive<PutSøknadPersonaliaRequestBody>()
                        // Saksbehandler skal ikke kunne sette kontonummer på en annen person. Det klienten sender, ignoreres.
                        val personalia = body.tilSøknadPersonalia(søknad.søknadId, søknad.ident).copy(kontonummer = null)
                        søknadService.lagrePersonalia(personalia)
                        call.respond(OK)
                    }
                }
                route("/barn") {
                    get {
                        val søknad = manuellSøknadMedTilgang("hent barn") ?: return@get
                        // Barn under 18 år på datoen papirsøknaden ble mottatt, ikke i dag
                        call.respond(barnService.hentBarn(søknad.ident, påDato = søknad.mottattDato))
                    }
                }
                route("/sistoppdatert") {
                    get {
                        val søknad = manuellSøknadMedTilgang("hent sist oppdatert") ?: return@get
                        val sistOppdatert = søknadService.hentSistOppdatertTidspunkt(søknad.søknadId)
                        if (sistOppdatert == null) {
                            call.respond(NotFound, "Fant ikke oppdatert-tidspunkt for søknad ${søknad.søknadId}")
                            return@get
                        }
                        call.respond(OK, sistOppdatert)
                    }
                }
            }
            route("/saksbehandler/seksjon/{søknadId}/{seksjonId}") {
                put {
                    val seksjonId = validerSeksjonIdParam() ?: return@put
                    val søknad = manuellSøknadMedTilgang("lagre seksjon") ?: return@put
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
                get {
                    val seksjonId = validerSeksjonIdParam() ?: return@get
                    val søknad = manuellSøknadMedTilgang("hent seksjon") ?: return@get

                    val seksjonsvar =
                        seksjonService.hentSeksjonsvar(søknad.søknadId, søknad.ident, seksjonId)
                            ?: run {
                                call.respond(NotFound, "Fant ikke seksjon med id $seksjonId for søknad ${søknad.søknadId}")
                                return@get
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
            route("/saksbehandler/seksjon/{søknadId}") {
                get {
                    val søknad = manuellSøknadMedTilgang("hent alle seksjoner") ?: return@get
                    val seksjoner = seksjonService.hentAlleSeksjonsvar(søknad.søknadId, søknad.ident)
                    if (seksjoner.isEmpty()) {
                        call.respond(NotFound, "Fant ingen seksjoner for søknad ${søknad.søknadId}")
                        return@get
                    }
                    call.respond(OK, seksjoner)
                }
            }
        }
    }
}

/**
 * Henter søknaden fra path-parameteren, sjekker at den er manuell, kjører tilgangskontroll for søknadens ident
 * og auditlogger handlingen. Svarer selv med feilstatus og returnerer null hvis noe ikke stemmer.
 */
private suspend fun RoutingContext.hentManuellSøknadMedTilgang(
    manuellSøknadService: ManuellSøknadService,
    tilgang: SaksbehandlerTilgang,
    auditlogg: Auditlogg,
    handling: String,
): Søknad? {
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
    if (!tilgang.sjekkTilgang(call, søknad.ident)) {
        call.respond(Forbidden)
        return null
    }
    auditlogg.logg(call.navIdent(), søknad.ident, handling)
    return søknad
}

private fun valider(request: ManuellSoknadRequestDTO): String? =
    when {
        !gyldigIdent.matches(request.ident) -> "ident må være 11 siffer"
        request.mottattDato.isAfter(LocalDate.now()) -> "mottattDato kan ikke være i fremtiden"
        request.journalpostId.isBlank() -> "journalpostId kan ikke være tom"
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
