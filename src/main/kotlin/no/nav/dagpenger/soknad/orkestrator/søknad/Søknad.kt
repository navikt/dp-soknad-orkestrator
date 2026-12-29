package no.nav.dagpenger.soknad.orkestrator.søknad

import no.nav.dagpenger.soknad.orkestrator.quizOpplysning.QuizOpplysning
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

class Søknad(
    val søknadId: UUID = UUID.randomUUID(),
    val ident: String,
    val tilstand: Tilstand = Tilstand.PÅBEGYNT,
    val opplysninger: List<QuizOpplysning<*>> = emptyList(),
    val oppdatertTidspunkt: LocalDateTime? = null,
    val innsendtTidspunkt: LocalDateTime? = null,
    val journalpostId: String? = null,
    val journalførtTidspunkt: LocalDateTime? = null,
    val slettetTidspunkt: LocalDateTime? = null,
    val kilde: Kilde = Kilde.DIGITAL,
    val opprettetAv: String? = null,
    val mottattDato: LocalDate? = null,
    // Fagsaken papirsøknaden hører til. Bare satt for manuelt registrerte søknader.
    val fagsakId: String? = null,
)

enum class Kilde {
    // Søknad fylt ut av innbygger i den digitale søknaden
    DIGITAL,

    // Papirsøknad som saksbehandler har registrert manuelt
    MANUELL,
}

enum class Tilstand {
    PÅBEGYNT,
    INNSENDT,
    JOURNALFØRT,
    SLETTET_AV_SYSTEM,
}
