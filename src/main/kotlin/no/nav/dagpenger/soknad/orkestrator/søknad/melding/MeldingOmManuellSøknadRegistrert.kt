package no.nav.dagpenger.soknad.orkestrator.søknad.melding

import com.github.navikt.tbd_libs.rapids_and_rivers.JsonMessage
import java.time.LocalDate
import java.util.UUID

class MeldingOmManuellSøknadRegistrert(
    private val søknadId: UUID,
    private val ident: String,
    private val journalpostId: String,
    private val mottattDato: LocalDate,
    private val skjemakode: String,
    private val opprettetAv: String,
    private val fagsakId: Long,
) {
    fun asMessage(): JsonMessage =
        JsonMessage.newMessage(
            eventName = EVENT_NAME,
            map =
                mapOf(
                    "ident" to ident,
                    "søknadId" to søknadId.toString(),
                    "journalpostId" to journalpostId,
                    "mottattDato" to mottattDato.toString(),
                    "skjemakode" to skjemakode,
                    "opprettetAv" to opprettetAv,
                    "fagsakId" to fagsakId,
                ),
        )

    companion object {
        const val EVENT_NAME = "manuell_søknad_registrert"
    }
}
