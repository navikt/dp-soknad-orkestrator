package no.nav.dagpenger.soknad.orkestrator.barn

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import no.nav.dagpenger.pdl.PersonOppslagBolk
import no.nav.dagpenger.soknad.orkestrator.utils.PdlTestUtil
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDate.now

class BarnServiceTest {
    private val personOppslagBolk = mockk<PersonOppslagBolk>()
    private val barnService = BarnService(personOppslagBolk) { "token" }

    @Test
    fun `hentBarn returnerer forventet respons`() {
        val barnUnder18År =
            PdlTestUtil().lagPdlPerson(
                fornavn = "fornavn1",
                mellomnavn = "mellomnavn1",
                etternavn = "etternavn1",
                fodselsdato = now().minusYears(7),
                alder = 7,
                fodseslnummer = "24225505906",
            )
        val barnOver18År =
            PdlTestUtil().lagPdlPerson(
                fornavn = "fornavn1",
                mellomnavn = "mellomnavn1",
                etternavn = "etternavn1",
                fodselsdato = now().minusYears(18),
                alder = 19,
                fodseslnummer = "24225505906",
            )
        coEvery { personOppslagBolk.hentBarn(any(), any()) } returns listOf(barnUnder18År, barnOver18År, barnUnder18År)

        runBlocking {
            val barn = barnService.hentBarn("24225505906")

            barn shouldHaveSize 2
            barn.forAll { barn ->
                barn.fornavn shouldBe barnUnder18År.fornavn
                barn.mellomnavn shouldBe barnUnder18År.mellomnavn
                barn.fornavnOgMellomnavn shouldBe "${barn.fornavn} ${barn.mellomnavn}"
                barn.etternavn shouldBe barnUnder18År.etternavn
                barn.fødselsdato shouldBe barnUnder18År.fodselsdato
                barn.bostedsland shouldBe "XUK"
                barn.alder shouldBe barnUnder18År.alder
            }
        }
    }

    @Test
    fun `hentBarn med påDato tar med barn som var under 18 år på datoen, selv om de er over 18 i dag`() {
        // given
        val påDato = LocalDate.of(2026, 1, 15)
        val fyller18DagenEtter = barn(fornavn = "fyller18DagenEtter", fødselsdato = LocalDate.of(2008, 1, 16), alder = 18)
        val fyller18PåDatoen = barn(fornavn = "fyller18PåDatoen", fødselsdato = LocalDate.of(2008, 1, 15), alder = 18)
        val under18 = barn(fornavn = "under18", fødselsdato = LocalDate.of(2015, 6, 1), alder = 11)
        coEvery { personOppslagBolk.hentBarn(any(), any()) } returns listOf(fyller18DagenEtter, fyller18PåDatoen, under18)

        runBlocking {
            // when
            val barn = barnService.hentBarn("24225505906", påDato = påDato)

            // then
            barn.map { it.fornavn } shouldBe listOf("fyller18DagenEtter", "under18")
        }
    }

    @Test
    fun `hentBarn uten påDato filtrerer på alder i dag`() {
        // given
        val over18IDag = barn(fornavn = "over18IDag", fødselsdato = LocalDate.of(2008, 1, 16), alder = 18)
        val under18IDag = barn(fornavn = "under18IDag", fødselsdato = LocalDate.of(2015, 6, 1), alder = 11)
        coEvery { personOppslagBolk.hentBarn(any(), any()) } returns listOf(over18IDag, under18IDag)

        runBlocking {
            // when
            val barn = barnService.hentBarn("24225505906")

            // then
            barn.map { it.fornavn } shouldBe listOf("under18IDag")
        }
    }

    private fun barn(
        fornavn: String,
        fødselsdato: LocalDate,
        alder: Long,
    ) = PdlTestUtil().lagPdlPerson(
        fornavn = fornavn,
        mellomnavn = "",
        etternavn = "etternavn",
        fodselsdato = fødselsdato,
        alder = alder,
        fodseslnummer = "24225505906",
    )

    @Test
    fun `hentBarn kaster exception hvis kall mot PDL feiler`() {
        coEvery { personOppslagBolk.hentBarn(any(), any()) } throws RuntimeException()

        runBlocking {
            shouldThrow<RuntimeException> {
                barnService.hentBarn("24225505906")
            }
        }
    }
}
