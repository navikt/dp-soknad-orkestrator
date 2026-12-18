package no.nav.dagpenger.soknad.orkestrator.søknad

import com.github.navikt.tbd_libs.rapids_and_rivers_api.RapidsConnection
import io.github.oshai.kotlinlogging.KotlinLogging
import no.nav.dagpenger.soknad.orkestrator.metrikker.SøknadMetrikker
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadKobletTilJournalpost
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadRepository
import no.nav.dagpenger.soknad.orkestrator.søknad.melding.MeldingOmInnsendingFerdigstilt
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import java.time.LocalDate
import java.util.UUID

/**
 * Manuell registrering av papirsøknader som allerede er journalført.
 * Saksbehandler fyller ut søknaden med de vanlige søknads- og seksjonstjenestene,
 * men innsendingen hopper over PDF og journalføring.
 */
class ManuellSøknadService(
    private val søknadRepository: SøknadRepository,
    private val søknadService: SøknadService,
) {
    private companion object {
        private val logg = KotlinLogging.logger {}
        private val sikkerlogg = KotlinLogging.logger("tjenestekall.ManuellSøknadService")
        private const val UNIQUE_VIOLATION = "23505"

        // Seksjonene finnSkjemaKode leser fra. De må finnes før søknaden kan sendes inn.
        private val PÅKREVDE_SEKSJONER = listOf("arbeidsforhold", "din-situasjon")
    }

    private lateinit var rapidsConnection: RapidsConnection

    fun setRapidsConnection(rapidsConnection: RapidsConnection) {
        this.rapidsConnection = rapidsConnection
    }

    fun opprett(
        ident: String,
        mottattDato: LocalDate,
        journalpostId: String,
        fagsakId: String,
        opprettetAv: String,
    ): UUID {
        søknadRepository.hentSøknadKobletTilJournalpost(journalpostId)?.let { eksisterende ->
            throw JournalpostErAlleredeKobletTilSøknad(journalpostId, eksisterende.manuellSøknadIdEllerNull())
        }

        val søknadId =
            try {
                søknadRepository.opprett(
                    Søknad(
                        ident = ident,
                        tilstand = Tilstand.PÅBEGYNT,
                        journalpostId = journalpostId,
                        kilde = Kilde.MANUELL,
                        opprettetAv = opprettetAv,
                        mottattDato = mottattDato,
                        fagsakId = fagsakId,
                    ),
                )
            } catch (e: ExposedSQLException) {
                // Unik indeks på journalpost_id for manuelle søknader fanger samtidige opprettelser
                if (e.sqlState == UNIQUE_VIOLATION) {
                    throw JournalpostErAlleredeKobletTilSøknad(journalpostId, eksisterendeManuellSøknadId(journalpostId))
                }
                throw e
            }

        logg.info { "Opprettet manuell søknad $søknadId for journalpost $journalpostId" }
        sikkerlogg.info { "Opprettet manuell søknad $søknadId for journalpost $journalpostId og ident $ident av $opprettetAv" }

        return søknadId
    }

    private fun eksisterendeManuellSøknadId(journalpostId: String): UUID? =
        søknadRepository.hentSøknadKobletTilJournalpost(journalpostId)?.manuellSøknadIdEllerNull()

    // Null hvis journalposten er koblet til en digital søknad. Den skal ikke vises til saksbehandler her.
    private fun SøknadKobletTilJournalpost.manuellSøknadIdEllerNull(): UUID? = søknadId.takeIf { kilde == Kilde.MANUELL }

    fun hent(søknadId: UUID): Søknad? = søknadRepository.hent(søknadId)

    /** Påbegynte manuelle søknader som saksbehandleren selv har opprettet, nyeste først. */
    fun hentPåbegynteOpprettetAv(navIdent: String): List<Søknad> = søknadRepository.hentPåbegynteManuelleSøknaderOpprettetAv(navIdent)

    /**
     * Sletter en påbegynt manuell søknad uten å publisere søknad_slettet eller søknad_endret_tilstand.
     * Innbygger har aldri sett søknaden og skal ikke merke noe. Returnerer false hvis søknaden ikke er påbegynt.
     */
    fun slett(søknad: Søknad): Boolean {
        require(søknad.kilde == Kilde.MANUELL) { "Søknad ${søknad.søknadId} er ikke manuelt registrert" }
        if (søknad.tilstand != Tilstand.PÅBEGYNT) {
            logg.warn { "Manuell søknad ${søknad.søknadId} er i tilstand ${søknad.tilstand}, og skal ikke slettes" }
            return false
        }
        søknadRepository.slett(søknad.søknadId, søknad.ident)
        SøknadMetrikker.slettet.labelValues("manuell").inc()
        logg.info { "Slettet manuell søknad ${søknad.søknadId}" }
        return true
    }

    fun sendInn(søknad: Søknad) {
        require(søknad.kilde == Kilde.MANUELL) { "Søknad ${søknad.søknadId} er ikke manuelt registrert" }
        if (søknad.tilstand != Tilstand.PÅBEGYNT) {
            throw ManuellSøknadKanIkkeSendesInn(søknad.søknadId, søknad.tilstand)
        }

        val journalpostId = requireNotNull(søknad.journalpostId) { "Manuell søknad ${søknad.søknadId} mangler journalpostId" }
        val mottattDato = requireNotNull(søknad.mottattDato) { "Manuell søknad ${søknad.søknadId} mangler mottattDato" }
        val opprettetAv = requireNotNull(søknad.opprettetAv) { "Manuell søknad ${søknad.søknadId} mangler opprettetAv" }
        val fagsakId = requireNotNull(søknad.fagsakId) { "Manuell søknad ${søknad.søknadId} mangler fagsakId" }
        val fagsystem = requireNotNull(fagsystemFor(fagsakId)) { "Manuell søknad ${søknad.søknadId} har ugyldig fagsakId" }

        // Regnes ut før tilstanden endres, slik at en ufullstendig søknad ikke blir stående som journalført.
        // finnSkjemaKode krever at seksjonene finnes, ellers feiler den med en uventet exception.
        val manglendeSeksjoner =
            PÅKREVDE_SEKSJONER - søknadService.hentLagredeSeksjonIder(søknad.søknadId, søknad.ident).toSet()
        if (manglendeSeksjoner.isNotEmpty()) {
            throw ManuellSøknadErUfullstendig(søknad.søknadId, manglendeSeksjoner)
        }
        val skjemakode = søknadService.finnSkjemaKode(søknad.ident, søknad.søknadId)

        val melding =
            MeldingOmInnsendingFerdigstilt(
                søknadId = søknad.søknadId,
                ident = søknad.ident,
                journalpostId = journalpostId,
                mottattDato = mottattDato,
                skjemakode = skjemakode,
                fagsakId = fagsakId,
                fagsystem = fagsystem,
                opprettetAv = opprettetAv,
            )
        // Publiseres før søknaden låses, som i SøknadService.sendInn. Feiler publiseringen, står søknaden
        // fortsatt som PÅBEGYNT og kan sendes inn på nytt. Mottakere må tåle at meldingen kommer mer enn én gang.
        rapidsConnection.publish(søknad.ident, melding.asMessage().toJson())

        val oppdatert =
            søknadRepository.markerManuellSøknadSomJournalført(
                søknadId = søknad.søknadId,
                journalpostId = journalpostId,
                innsendtTidspunkt = mottattDato.atStartOfDay(),
            )
        if (!oppdatert) {
            // Samtidig innsending: en annen forespørsel låste søknaden mellom sjekken over og nå.
            logg.warn { "Manuell søknad ${søknad.søknadId} var ikke lenger påbegynt etter publisering" }
            throw ManuellSøknadKanIkkeSendesInn(søknad.søknadId, søknad.tilstand)
        }
        SøknadMetrikker.mottatt.labelValues("manuell").inc()

        logg.info { "Publiserte ${MeldingOmInnsendingFerdigstilt.EVENT_NAME} for søknad ${søknad.søknadId}" }
        sikkerlogg.info {
            "Publiserte ${MeldingOmInnsendingFerdigstilt.EVENT_NAME} for søknad ${søknad.søknadId} og ident ${søknad.ident}"
        }
    }
}

class JournalpostErAlleredeKobletTilSøknad(
    journalpostId: String,
    // Den eksisterende manuelle søknaden. Null hvis journalposten er koblet til en digital søknad.
    val søknadId: UUID?,
) : RuntimeException("Journalpost $journalpostId er allerede koblet til en søknad")

class ManuellSøknadKanIkkeSendesInn(
    søknadId: UUID,
    tilstand: Tilstand,
) : RuntimeException("Manuell søknad $søknadId kan ikke sendes inn i tilstand $tilstand")

class ManuellSøknadErUfullstendig(
    søknadId: UUID,
    val manglendeSeksjoner: List<String>,
) : RuntimeException("Manuell søknad $søknadId mangler seksjonene ${manglendeSeksjoner.joinToString()}")
