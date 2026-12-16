package no.nav.dagpenger.soknad.orkestrator.søknad

import com.github.navikt.tbd_libs.rapids_and_rivers.test_support.TestRapid
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import no.nav.dagpenger.soknad.orkestrator.db.Postgres.dataSource
import no.nav.dagpenger.soknad.orkestrator.db.Postgres.withMigratedDb
import no.nav.dagpenger.soknad.orkestrator.quizOpplysning.db.QuizOpplysningRepositoryPostgres
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadPersonaliaRepository
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadRepository
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.SeksjonRepository
import java.time.LocalDate
import kotlin.test.BeforeTest
import kotlin.test.Test

class ManuellSøknadServiceTest {
    private val testRapid = TestRapid()
    private lateinit var søknadRepository: SøknadRepository
    private lateinit var seksjonRepository: SeksjonRepository
    private lateinit var manuellSøknadService: ManuellSøknadService
    private val ident = "12345678910"
    private val journalpostId = "598116231"
    private val mottattDato = LocalDate.of(2026, 1, 15)
    private val saksbehandler = "Z123456"

    @BeforeTest
    fun setup() {
        withMigratedDb {
            søknadRepository = SøknadRepository(dataSource, QuizOpplysningRepositoryPostgres(dataSource))
            seksjonRepository = SeksjonRepository(dataSource, søknadRepository)
            val søknadService =
                SøknadService(
                    søknadRepository = søknadRepository,
                    søknadPersonaliaRepository = SøknadPersonaliaRepository(dataSource),
                    seksjonRepository = seksjonRepository,
                ).also { it.setRapidsConnection(testRapid) }
            manuellSøknadService =
                ManuellSøknadService(søknadRepository, søknadService).also { it.setRapidsConnection(testRapid) }
        }
        testRapid.reset()
    }

    private fun opprettOgFyllUt(): Søknad {
        val søknadId = manuellSøknadService.opprett(ident, mottattDato, journalpostId, saksbehandler)
        seksjonRepository.lagre(
            søknadId = søknadId,
            ident = ident,
            seksjonId = "arbeidsforhold",
            seksjonsvar = """{"registrerteArbeidsforhold":[{"hvordanHarDetteArbeidsforholdetEndretSeg":"jegErPermittert"}]}""",
            pdfGrunnlag = "{}",
        )
        seksjonRepository.lagre(
            søknadId = søknadId,
            ident = ident,
            seksjonId = "din-situasjon",
            seksjonsvar = """{"harDuMottattDagpengerFraNavILøpetAvDeSiste52Ukene":"nei"}""",
            pdfGrunnlag = "{}",
        )
        return manuellSøknadService.hent(søknadId)!!
    }

    @Test
    fun `opprett lagrer manuell søknad med journalpostId, mottattDato og saksbehandler`() {
        // when
        val søknadId = manuellSøknadService.opprett(ident, mottattDato, journalpostId, saksbehandler)

        // then
        val søknad = søknadRepository.hent(søknadId)!!
        søknad.kilde shouldBe Kilde.MANUELL
        søknad.tilstand shouldBe Tilstand.PÅBEGYNT
        søknad.journalpostId shouldBe journalpostId
        søknad.mottattDato shouldBe mottattDato
        søknad.opprettetAv shouldBe saksbehandler
        søknad.ident shouldBe ident
        testRapid.inspektør.size shouldBe 0
    }

    @Test
    fun `opprett feiler når journalposten allerede er koblet til en søknad`() {
        // given
        manuellSøknadService.opprett(ident, mottattDato, journalpostId, saksbehandler)

        // when / then
        shouldThrow<JournalpostErAlleredeKobletTilSøknad> {
            manuellSøknadService.opprett(ident, mottattDato, journalpostId, saksbehandler)
        }
    }

    @Test
    fun `sendInn setter tilstand JOURNALFØRT, innsendt tidspunkt og journalpostId`() {
        // given
        val søknad = opprettOgFyllUt()

        // when
        manuellSøknadService.sendInn(søknad)

        // then
        val oppdatert = søknadRepository.hent(søknad.søknadId)!!
        oppdatert.tilstand shouldBe Tilstand.JOURNALFØRT
        oppdatert.innsendtTidspunkt shouldBe mottattDato.atStartOfDay()
        oppdatert.journalpostId shouldBe journalpostId
    }

    @Test
    fun `sendInn publiserer manuell_søknad_registrert med riktig skjemakode og ident som nøkkel`() {
        // given
        val søknad = opprettOgFyllUt()

        // when
        manuellSøknadService.sendInn(søknad)

        // then
        testRapid.inspektør.size shouldBe 1
        testRapid.inspektør.key(0) shouldBe ident
        with(testRapid.inspektør.message(0)) {
            this["@event_name"].asString() shouldBe "manuell_søknad_registrert"
            this["ident"].asString() shouldBe ident
            this["søknadId"].asString() shouldBe søknad.søknadId.toString()
            this["journalpostId"].asString() shouldBe journalpostId
            this["mottattDato"].asString() shouldBe "2026-01-15"
            this["skjemakode"].asString() shouldBe "04-01.04"
            this["opprettetAv"].asString() shouldBe saksbehandler
        }
    }

    @Test
    fun `sendInn publiserer ikke søknad_klar_til_journalføring eller dokumentkrav_innsendt`() {
        // given
        val søknad = opprettOgFyllUt()

        // when
        manuellSøknadService.sendInn(søknad)

        // then
        val eventNavn = (0 until testRapid.inspektør.size).map { testRapid.inspektør.message(it)["@event_name"].asString() }
        eventNavn shouldBe listOf("manuell_søknad_registrert")
    }

    @Test
    fun `sendInn feiler når søknaden allerede er sendt inn`() {
        // given
        val søknad = opprettOgFyllUt()
        manuellSøknadService.sendInn(søknad)
        testRapid.reset()

        // when / then
        shouldThrow<ManuellSøknadKanIkkeSendesInn> {
            manuellSøknadService.sendInn(manuellSøknadService.hent(søknad.søknadId)!!)
        }
        testRapid.inspektør.size shouldBe 0
    }

    @Test
    fun `slett fjerner påbegynt manuell søknad uten å publisere meldinger`() {
        // given
        val søknad = opprettOgFyllUt()
        testRapid.reset()

        // when
        val slettet = manuellSøknadService.slett(søknad)

        // then
        slettet shouldBe true
        søknadRepository.hent(søknad.søknadId) shouldBe null
        testRapid.inspektør.size shouldBe 0
    }

    @Test
    fun `hentSøknadIdFraJournalPostId finner journalført manuell søknad, men ikke påbegynt`() {
        // given
        val søknad = opprettOgFyllUt()

        // then
        søknadRepository.hentSøknadIdFraJournalPostId(journalpostId, ident) shouldBe null

        // when
        manuellSøknadService.sendInn(søknad)

        // then
        søknadRepository.hentSøknadIdFraJournalPostId(journalpostId, ident) shouldBe søknad.søknadId
    }

    @Test
    fun `digital søknad er ikke manuell`() {
        // given
        val søknadId = søknadRepository.opprett(Søknad(ident = ident))

        // then
        søknadRepository.hentKilde(søknadId) shouldBe Kilde.DIGITAL
        søknadRepository.hent(søknadId)!!.kilde shouldBe Kilde.DIGITAL
    }
}
