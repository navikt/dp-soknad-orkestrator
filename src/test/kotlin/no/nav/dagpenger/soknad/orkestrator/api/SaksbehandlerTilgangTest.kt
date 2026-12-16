package no.nav.dagpenger.soknad.orkestrator.api

import io.kotest.matchers.shouldBe
import io.ktor.server.application.ApplicationCall
import io.mockk.mockk
import no.nav.dagpenger.soknad.orkestrator.api.auth.SaksbehandlerTilgang
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test

class SaksbehandlerTilgangTest {
    private val call = mockk<ApplicationCall>(relaxed = true)
    private val ident = "12345678910"

    @Test
    fun `stubben feiler lukket i prod-gcp`() {
        SaksbehandlerTilgang(clusterName = "prod-gcp").sjekkTilgang(call, ident) shouldBe false
    }

    @Test
    fun `stubben slipper gjennom i dev-gcp og lokalt`() {
        SaksbehandlerTilgang(clusterName = "dev-gcp").sjekkTilgang(call, ident) shouldBe true
        SaksbehandlerTilgang(clusterName = null).sjekkTilgang(call, ident) shouldBe true
    }

    // 🔴 Rød sone: testskjeletter for forventet oppførsel. Implementeres av utvikler sammen med tilgangskontrollen.

    @Test
    @Disabled("Rød sone – implementeres av utvikler")
    fun `saksbehandler uten saksbehandlergruppe får 403`() {
        // given et gyldig Azure-token uten noen av saksbehandlergruppene
        // when saksbehandler kaller en saksbehandlerrute for en manuell søknad
        // then svarer API-et 403 Forbidden og søknaden hentes ikke
    }

    @Test
    @Disabled("Rød sone – implementeres av utvikler")
    fun `adressebeskyttet person uten riktig gruppe gir 403`() {
        // given en person med adressebeskyttelse (fortrolig, strengt fortrolig eller strengt fortrolig utland)
        // and en saksbehandler uten gruppen for den aktuelle graderingen
        // when saksbehandler oppretter eller henter en manuell søknad for personen
        // then svarer API-et 403 Forbidden og ingen persondata returneres
    }

    @Test
    @Disabled("Rød sone – implementeres av utvikler")
    fun `skjermet person gir 403`() {
        // given en skjermet person
        // and en saksbehandler uten gruppen for skjermede personer
        // when saksbehandler oppretter eller henter en manuell søknad for personen
        // then svarer API-et 403 Forbidden
    }

    @Test
    @Disabled("Rød sone – implementeres av utvikler")
    fun `egen ansatt gir 403`() {
        // given en person som er ansatt i Nav (egen ansatt)
        // and en saksbehandler uten gruppen for egne ansatte
        // when saksbehandler oppretter eller henter en manuell søknad for personen
        // then svarer API-et 403 Forbidden
    }

    @Test
    @Disabled("Rød sone – implementeres av utvikler")
    fun `auditlogg kalles ved oppslag`() {
        // given en saksbehandler med tilgang til personen
        // when saksbehandler henter en manuell søknad, personalia, barn eller seksjoner for personen
        // then skrives én CEF-auditlinje med NAVident, personens ident, handling og tidspunkt
        // and ident skrives ikke til vanlig logg
    }
}
