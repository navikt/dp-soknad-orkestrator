package no.nav.dagpenger.soknad.orkestrator.søknad.melding

import io.kotest.matchers.shouldBe
import no.nav.dagpenger.soknad.orkestrator.config.objectMapper
import no.nav.dagpenger.soknad.orkestrator.søknad.Fagsystem
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.UUID

class MeldingOmInnsendingFerdigstiltTest {
    private fun melding(skjemakode: String) =
        MeldingOmInnsendingFerdigstilt(
            søknadId = UUID.randomUUID(),
            ident = "12345678910",
            journalpostId = "598116231",
            mottattDato = LocalDate.of(2026, 1, 15),
            skjemakode = skjemakode,
            fagsakId = "123456789",
            fagsystem = Fagsystem.ARENA,
            opprettetAv = "Z123456",
        )

    @Test
    fun `tittel følger skjemakoden`() {
        // given
        val forventet =
            mapOf(
                "04-01.03" to "Søknad om dagpenger (ikke permittert)",
                "04-01.04" to "Søknad om dagpenger ved permittering",
                "04-16.03" to "Søknad om gjenopptak av dagpenger",
                "04-16.04" to "Søknad om gjenopptak av dagpenger ved permittering",
            )

        forventet.forEach { (skjemakode, tittel) ->
            // when
            val json = objectMapper.readTree(melding(skjemakode).asMessage().toJson())

            // then
            json["tittel"].asString() shouldBe tittel
        }
    }

    @Test
    fun `tittel faller tilbake til Søknad om dagpenger for ukjent skjemakode`() {
        // when
        val json = objectMapper.readTree(melding("99-99.99").asMessage().toJson())

        // then
        json["tittel"].asString() shouldBe "Søknad om dagpenger"
    }
}
