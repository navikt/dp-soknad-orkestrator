package no.nav.dagpenger.soknad.orkestrator.søknad

import com.github.navikt.tbd_libs.rapids_and_rivers.asLocalDateTime
import com.github.navikt.tbd_libs.rapids_and_rivers.test_support.TestRapid
import com.github.navikt.tbd_libs.rapids_and_rivers_api.RapidsConnection
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import no.nav.dagpenger.soknad.orkestrator.db.Postgres.dataSource
import no.nav.dagpenger.soknad.orkestrator.db.Postgres.withMigratedDb
import no.nav.dagpenger.soknad.orkestrator.quizOpplysning.db.QuizOpplysningRepositoryPostgres
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadPersonaliaRepository
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadRepository
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.SeksjonRepository
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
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
    private val fagsakId = "123456789"
    private lateinit var søknadService: SøknadService

    @BeforeTest
    fun setup() {
        withMigratedDb {
            søknadRepository = SøknadRepository(dataSource, QuizOpplysningRepositoryPostgres(dataSource))
            seksjonRepository = SeksjonRepository(dataSource, søknadRepository)
            søknadService =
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

    private fun opprettOgFyllUt(
        journalpostId: String = this.journalpostId,
        opprettetAv: String = saksbehandler,
        harMottattDagpengerSiste52Uker: String = "nei",
        fagsakId: String = this.fagsakId,
    ): Søknad {
        val søknadId = manuellSøknadService.opprett(ident, mottattDato, journalpostId, fagsakId, opprettetAv)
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
            seksjonsvar = """{"harDuMottattDagpengerFraNavILøpetAvDeSiste52Ukene":"$harMottattDagpengerSiste52Uker"}""",
            pdfGrunnlag = "{}",
        )
        return manuellSøknadService.hent(søknadId)!!
    }

    @Test
    fun `opprett lagrer manuell søknad med journalpostId, mottattDato og saksbehandler`() {
        // when
        val søknadId = manuellSøknadService.opprett(ident, mottattDato, journalpostId, fagsakId, saksbehandler)

        // then
        val søknad = søknadRepository.hent(søknadId)!!
        søknad.kilde shouldBe Kilde.MANUELL
        søknad.tilstand shouldBe Tilstand.PÅBEGYNT
        søknad.journalpostId shouldBe journalpostId
        søknad.mottattDato shouldBe mottattDato
        søknad.opprettetAv shouldBe saksbehandler
        søknad.fagsakId shouldBe fagsakId
        søknad.ident shouldBe ident
        testRapid.inspektør.size shouldBe 0
    }

    @Test
    fun `opprett feiler med eksisterende søknadId når journalposten allerede er koblet til en manuell søknad`() {
        // given
        val eksisterendeSøknadId = manuellSøknadService.opprett(ident, mottattDato, journalpostId, fagsakId, saksbehandler)

        // when
        val feil =
            shouldThrow<JournalpostErAlleredeKobletTilSøknad> {
                manuellSøknadService.opprett(ident, mottattDato, journalpostId, fagsakId, saksbehandler)
            }

        // then
        feil.søknadId shouldBe eksisterendeSøknadId
    }

    @Test
    fun `opprett feiler uten søknadId når journalposten er koblet til en digital søknad`() {
        // given
        søknadRepository.opprett(Søknad(ident = ident, journalpostId = journalpostId))

        // when
        val feil =
            shouldThrow<JournalpostErAlleredeKobletTilSøknad> {
                manuellSøknadService.opprett(ident, mottattDato, journalpostId, fagsakId, saksbehandler)
            }

        // then
        feil.søknadId shouldBe null
    }

    @Test
    fun `hentPåbegynteOpprettetAv returnerer bare saksbehandlerens påbegynte manuelle søknader, nyeste først`() {
        // given
        val eldste = opprettOgFyllUt(journalpostId = "1")
        val innsendt = opprettOgFyllUt(journalpostId = "2")
        manuellSøknadService.sendInn(innsendt)
        val nyeste = opprettOgFyllUt(journalpostId = "3")
        opprettOgFyllUt(journalpostId = "4", opprettetAv = "Z999999")
        søknadRepository.opprett(Søknad(ident = ident))

        // when
        val søknader = manuellSøknadService.hentPåbegynteOpprettetAv(saksbehandler)

        // then
        søknader.map { it.søknadId } shouldBe listOf(nyeste.søknadId, eldste.søknadId)
        søknader.forEach { it.fagsakId shouldBe fagsakId }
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
    fun `sendInn publiserer innsending_ferdigstilt i dp-mottak-format med ident som nøkkel`() {
        // given
        val søknad = opprettOgFyllUt()

        // when
        manuellSøknadService.sendInn(søknad)

        // then
        testRapid.inspektør.size shouldBe 1
        testRapid.inspektør.key(0) shouldBe ident
        with(testRapid.inspektør.message(0)) {
            this["@event_name"].asString() shouldBe "innsending_ferdigstilt"
            this["fødselsnummer"].asString() shouldBe ident
            this["journalpostId"].asString() shouldBe journalpostId
            this["datoRegistrert"].asLocalDateTime() shouldBe LocalDateTime.of(2026, 1, 15, 0, 0)
            this["skjemaKode"].asString() shouldBe "NAV 04-01.04"
            this["tittel"].asString() shouldBe "Søknad om dagpenger ved permittering"
            this["type"].asString() shouldBe "NySøknad"
            this["fagsakId"].isTextual shouldBe true
            this["fagsakId"].asString() shouldBe fagsakId
            this["fagsystem"].asString() shouldBe "ARENA"
            this["søknadsData"]["søknad_uuid"].asString() shouldBe søknad.søknadId.toString()
            this["bruk-dp-behandling"].asBoolean() shouldBe true
            this["kilde"].asString() shouldBe "MANUELL"
            this["opprettetAv"].asString() shouldBe saksbehandler
            has("aktørId") shouldBe false
        }
    }

    @Test
    fun `sendInn publiserer innsending_ferdigstilt med fagsystem ARENA og fagsakId som streng for numerisk fagsakId`() {
        // given
        val søknad = opprettOgFyllUt(fagsakId = "2147483647")

        // when
        manuellSøknadService.sendInn(søknad)

        // then
        with(testRapid.inspektør.message(0)) {
            this["fagsakId"].isTextual shouldBe true
            this["fagsakId"].asString() shouldBe "2147483647"
            this["fagsystem"].asString() shouldBe "ARENA"
        }
    }

    @Test
    fun `sendInn publiserer innsending_ferdigstilt med fagsystem DAGPENGER og UUID-en for fagsakId fra dp-sak`() {
        // given
        val dpSakId = UUID.randomUUID().toString()
        val søknad = opprettOgFyllUt(fagsakId = dpSakId)

        // when
        manuellSøknadService.sendInn(søknad)

        // then
        with(testRapid.inspektør.message(0)) {
            this["fagsakId"].asString() shouldBe dpSakId
            this["fagsystem"].asString() shouldBe "DAGPENGER"
        }
    }

    @Test
    fun `sendInn publiserer innsending_ferdigstilt med type Gjenopptak for gjenopptakssøknad`() {
        // given
        val søknad = opprettOgFyllUt(harMottattDagpengerSiste52Uker = "ja")

        // when
        manuellSøknadService.sendInn(søknad)

        // then
        with(testRapid.inspektør.message(0)) {
            this["skjemaKode"].asString() shouldBe "NAV 04-16.04"
            this["type"].asString() shouldBe "Gjenopptak"
            this["tittel"].asString() shouldBe "Søknad om gjenopptak av dagpenger ved permittering"
        }
    }

    @Test
    fun `sendInn lar søknaden stå som PÅBEGYNT når publisering feiler, slik at den kan sendes inn på nytt`() {
        // given
        val søknad = opprettOgFyllUt()
        val feilendeRapid = mockk<RapidsConnection>()
        every { feilendeRapid.publish(any(), any<String>()) } throws RuntimeException("Kafka er nede")
        val serviceMedFeilendeRapid =
            ManuellSøknadService(søknadRepository, søknadService).also { it.setRapidsConnection(feilendeRapid) }

        // when
        shouldThrow<RuntimeException> { serviceMedFeilendeRapid.sendInn(søknad) }

        // then
        val etterFeil = søknadRepository.hent(søknad.søknadId)!!
        etterFeil.tilstand shouldBe Tilstand.PÅBEGYNT
        etterFeil.innsendtTidspunkt shouldBe null

        // when
        manuellSøknadService.sendInn(etterFeil)

        // then
        søknadRepository.hent(søknad.søknadId)!!.tilstand shouldBe Tilstand.JOURNALFØRT
        testRapid.inspektør.size shouldBe 1
    }

    @Test
    fun `sendInn publiserer ikke søknad_klar_til_journalføring eller dokumentkrav_innsendt`() {
        // given
        val søknad = opprettOgFyllUt()

        // when
        manuellSøknadService.sendInn(søknad)

        // then
        val eventNavn = (0 until testRapid.inspektør.size).map { testRapid.inspektør.message(it)["@event_name"].asString() }
        eventNavn shouldBe listOf("innsending_ferdigstilt")
    }

    @Test
    fun `sendInn feiler med ManuellSøknadErUfullstendig når seksjonene mangler, og lar søknaden stå som PÅBEGYNT`() {
        // given
        val søknadId = manuellSøknadService.opprett(ident, mottattDato, journalpostId, fagsakId, saksbehandler)
        val søknad = manuellSøknadService.hent(søknadId)!!

        // when
        val feil =
            shouldThrow<ManuellSøknadErUfullstendig> {
                manuellSøknadService.sendInn(søknad)
            }

        // then
        feil.manglendeSeksjoner shouldBe listOf("arbeidsforhold", "din-situasjon")
        søknadRepository.hent(søknadId)!!.tilstand shouldBe Tilstand.PÅBEGYNT
        testRapid.inspektør.size shouldBe 0
    }

    @Test
    fun `sendInn feiler med ManuellSøknadErUfullstendig når bare din-situasjon mangler`() {
        // given
        val søknadId = manuellSøknadService.opprett(ident, mottattDato, journalpostId, fagsakId, saksbehandler)
        seksjonRepository.lagre(
            søknadId = søknadId,
            ident = ident,
            seksjonId = "arbeidsforhold",
            seksjonsvar = """{"registrerteArbeidsforhold":[]}""",
            pdfGrunnlag = "{}",
        )
        val søknad = manuellSøknadService.hent(søknadId)!!

        // when
        val feil =
            shouldThrow<ManuellSøknadErUfullstendig> {
                manuellSøknadService.sendInn(søknad)
            }

        // then
        feil.manglendeSeksjoner shouldBe listOf("din-situasjon")
        testRapid.inspektør.size shouldBe 0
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
