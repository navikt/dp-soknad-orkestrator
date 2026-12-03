package no.nav.dagpenger.soknad.orkestrator.søknad

import com.github.navikt.tbd_libs.rapids_and_rivers.test_support.TestRapid
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.every
import io.mockk.mockk
import no.nav.dagpenger.soknad.orkestrator.søknad.behov.BehovForJournalføringAvSøknadPdfOgVedlegg
import no.nav.dagpenger.soknad.orkestrator.søknad.mottak.SøknadPdfGenerertOgMellomlagretMottak
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.SeksjonService
import no.nav.dagpenger.soknad.orkestrator.utils.asUUID
import org.junit.jupiter.api.BeforeEach
import java.time.LocalDateTime
import java.util.UUID
import kotlin.test.Test

class SøknadPdfGenerertOgMellomlagretMottakTest {
    private val søknadId = UUID.fromString("123e4567-e89b-12d3-a456-426614174000")
    private val ident = "12345678903"
    private val rapidsConnection = TestRapid()
    private val søknadService: SøknadService = mockk<SøknadService>(relaxed = true)
    private val seksjonService: SeksjonService = mockk<SeksjonService>(relaxed = true)

    init {
        SøknadPdfGenerertOgMellomlagretMottak(rapidsConnection, søknadService, seksjonService)
    }

    @BeforeEach
    fun setUp() {
        rapidsConnection.reset()
    }

    @Test
    fun `onPacket leser melding og behandler den som forventet`() {
        rapidsConnection.sendTestMessage(genererOgMellomlagreSøknadPdfLøsning)

        rapidsConnection.inspektør.size shouldBe 1
        with(rapidsConnection.inspektør) {
            message(0)["søknadId"].asUUID() shouldBe søknadId
            message(0)["ident"].asString() shouldBe ident
            message(0)[BehovForJournalføringAvSøknadPdfOgVedlegg.BEHOV] shouldNotBe null
        }
    }

    @Test
    fun `onPacket behandler er permittert og er gjenopptak korrekt`() {
        every { søknadService.finnSkjemaKode(any(), any()) } returns "04-16.04"

        rapidsConnection.sendTestMessage(genererOgMellomlagreSøknadPdfLøsning)

        with(rapidsConnection.inspektør) {
            message(0)["søknadId"].asUUID() shouldBe søknadId
            message(0)["ident"].asString() shouldBe ident
            message(0)[BehovForJournalføringAvSøknadPdfOgVedlegg.BEHOV] shouldNotBe null
            message(0)[BehovForJournalføringAvSøknadPdfOgVedlegg.BEHOV]["hovedDokument"]["skjemakode"].asString() shouldBe "04-16.04"
        }
    }

    @Test
    fun `onPacket behandler er permittert og er ikke gjenopptak korrekt`() {
        every { søknadService.finnSkjemaKode(any(), any()) } returns "04-01.04"

        rapidsConnection.sendTestMessage(genererOgMellomlagreSøknadPdfLøsning)

        with(rapidsConnection.inspektør) {
            message(0)["søknadId"].asUUID() shouldBe søknadId
            message(0)["ident"].asString() shouldBe ident
            message(0)[BehovForJournalføringAvSøknadPdfOgVedlegg.BEHOV] shouldNotBe null
            message(0)[BehovForJournalføringAvSøknadPdfOgVedlegg.BEHOV]["hovedDokument"]["skjemakode"].asString() shouldBe "04-01.04"
        }
    }

    @Test
    fun `onPacket behandler er ikke permittert og er gjenopptak  korrekt`() {
        every { søknadService.finnSkjemaKode(any(), any()) } returns "04-16.03"

        rapidsConnection.sendTestMessage(genererOgMellomlagreSøknadPdfLøsning)

        with(rapidsConnection.inspektør) {
            message(0)["søknadId"].asUUID() shouldBe søknadId
            message(0)["ident"].asString() shouldBe ident
            message(0)[BehovForJournalføringAvSøknadPdfOgVedlegg.BEHOV] shouldNotBe null
            message(0)[BehovForJournalføringAvSøknadPdfOgVedlegg.BEHOV]["hovedDokument"]["skjemakode"].asString() shouldBe "04-16.03"
        }
    }

    @Test
    fun `onPacket behandler er ikke permittert og er ikke gjenopptak korrekt`() {
        every { søknadService.finnSkjemaKode(any(), any()) } returns "04-01.03"

        rapidsConnection.sendTestMessage(genererOgMellomlagreSøknadPdfLøsning)
        with(rapidsConnection.inspektør) {
            message(0)["søknadId"].asUUID() shouldBe søknadId
            message(0)["ident"].asString() shouldBe ident
            message(0)[BehovForJournalføringAvSøknadPdfOgVedlegg.BEHOV] shouldNotBe null
            message(0)[BehovForJournalføringAvSøknadPdfOgVedlegg.BEHOV]["hovedDokument"]["skjemakode"].asString() shouldBe "04-01.03"
        }
    }

    @Test
    fun `skal sende med innsendt tidspunkt for søknaden i behovet`() {
        val innsendtTidspunkt = LocalDateTime.of(2026, 11, 30, 23, 59, 12)
        every { søknadService.finnInnsendtTidspunkt(ident, søknadId) } returns innsendtTidspunkt

        rapidsConnection.sendTestMessage(genererOgMellomlagreSøknadPdfLøsning)

        rapidsConnection.inspektør.message(0)["søknadInnsendtTidspunkt"].asString() shouldBe "2026-11-30T23:59:12"
    }

    @Test
    fun `skal ikke sende med søknadInnsendtTidspunkt når søknaden mangler innsendt tidspunkt`() {
        every { søknadService.finnInnsendtTidspunkt(ident, søknadId) } returns null

        rapidsConnection.sendTestMessage(genererOgMellomlagreSøknadPdfLøsning)

        rapidsConnection.inspektør.size shouldBe 1
        rapidsConnection.inspektør.message(0).has("søknadInnsendtTidspunkt") shouldBe false
    }

    private val genererOgMellomlagreSøknadPdfLøsning =
        //language=json
        """
        {
          "@id": "675eb2c2-bfba-4939-926c-cf5aac73d163",
          "@event_name": "behov",
          "@behov": ["generer_og_mellomlagre_søknad_pdf"],
          "@opprettet": "2024-02-21T11:00:27.899791748",
          "@final": true,
          "@løsning": {"generer_og_mellomlagre_søknad_pdf": [
               {
                 "metainfo": {
                   "innhold": "netto.pdf",
                   "filtype": "PDF", 
                   "variant": "NETTO"
                 },
                 "urn": "urn:vedlegg:soknadId/netto.pdf"
               },
               {
                 "metainfo": {
                   "innhold": "brutto.pdf",
                   "filtype": "PDF",
                   "variant": "BRUTTO"
                 },
                 "urn": "urn:vedlegg:soknadId/brutto.pdf"
               }
             ]},
          "ident": "$ident",
          "søknadId": "$søknadId"
        }
        """.trimIndent()
}
