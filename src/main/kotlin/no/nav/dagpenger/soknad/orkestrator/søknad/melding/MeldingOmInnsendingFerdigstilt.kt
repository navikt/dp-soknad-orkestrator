package no.nav.dagpenger.soknad.orkestrator.søknad.melding

import com.github.navikt.tbd_libs.rapids_and_rivers.JsonMessage
import no.nav.dagpenger.soknad.orkestrator.søknad.Fagsystem
import java.time.LocalDate
import java.util.UUID

/**
 * innsending_ferdigstilt for manuelt registrerte papirsøknader, i samme format som dp-mottak sender.
 * Feltene kilde og opprettetAv skiller meldingen fra dp-mottaks.
 */
class MeldingOmInnsendingFerdigstilt(
    private val søknadId: UUID,
    private val ident: String,
    private val journalpostId: String,
    private val mottattDato: LocalDate,
    private val skjemakode: String,
    private val fagsakId: String,
    private val fagsystem: Fagsystem,
    private val opprettetAv: String,
) {
    fun asMessage(): JsonMessage =
        JsonMessage.newMessage(
            eventName = EVENT_NAME,
            map =
                mapOf(
                    "fødselsnummer" to ident,
                    "journalpostId" to journalpostId,
                    "datoRegistrert" to mottattDato.atStartOfDay(),
                    "skjemaKode" to "NAV $skjemakode",
                    "tittel" to tittel(),
                    "type" to type(),
                    "fagsakId" to fagsakId,
                    "fagsystem" to fagsystem.name,
                    "søknadsData" to mapOf("søknad_uuid" to søknadId.toString()),
                    "bruk-dp-behandling" to true,
                    "kilde" to "MANUELL",
                    "opprettetAv" to opprettetAv,
                ),
        )

    private fun type(): String = if (skjemakode.startsWith("04-16")) "Gjenopptak" else "NySøknad"

    private fun tittel(): String =
        when (skjemakode) {
            "04-01.03" -> "Søknad om dagpenger (ikke permittert)"
            "04-01.04" -> "Søknad om dagpenger ved permittering"
            "04-16.03" -> "Søknad om gjenopptak av dagpenger"
            "04-16.04" -> "Søknad om gjenopptak av dagpenger ved permittering"
            else -> error("Ukjent skjemakode $skjemakode for søknad $søknadId")
        }

    companion object {
        const val EVENT_NAME = "innsending_ferdigstilt"
    }
}
