package no.nav.dagpenger.soknad.orkestrator.arbeidsforhold

import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import no.nav.dagpenger.soknad.orkestrator.personalia.PersonNavnDto
import no.nav.dagpenger.soknad.orkestrator.personalia.PersonaliaService
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalDate
import kotlin.test.Test

class ArbeidsforholdServiceTest {
    private val aaregKlient = mockk<AaregKlient>()
    private val enhetsregisterKlient = mockk<EnhetsregisterKlient>()
    private val personaliaService = mockk<PersonaliaService>()
    private val arbeidsforholdService = ArbeidsforholdService(aaregKlient, enhetsregisterKlient, personaliaService)

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `henter personnavn en gang per ident per forespørsel også ved feil`(oppslagFeiler: Boolean) =
        runBlocking {
            coEvery { aaregKlient.hentArbeidsforhold(any(), any()) } returns
                """
                [
                  {
                    "navArbeidsforholdId": 12345,
                    "arbeidssted": {"identer": [{"type": "FOLKEREGISTERIDENT", "ident": "01010112345"}]},
                    "ansettelsesperiode": {"startdato": "2020-01-01"}
                  },
                  {
                    "navArbeidsforholdId": 67890,
                    "arbeidssted": {"identer": [{"type": "FOLKEREGISTERIDENT", "ident": "01010112345"}]},
                    "ansettelsesperiode": {"startdato": "2026-01-01"}
                  },
                  {
                    "navArbeidsforholdId": 67891,
                    "arbeidssted": {"identer": [{"type": "FOLKEREGISTERIDENT", "ident": "12345678910"}]},
                    "ansettelsesperiode": {"startdato": "2026-06-01"}
                  }
                ]
                """.trimIndent()
            if (oppslagFeiler) {
                coEvery { personaliaService.hentPersonNavn("01010112345", "token") } throws
                    IllegalStateException("Feil i personoppslag")
            } else {
                coEvery { personaliaService.hentPersonNavn("01010112345", "token") } returns
                    PersonNavnDto(fornavn = "Ola", mellomnavn = "", etternavn = "Nordmann")
            }
            coEvery { personaliaService.hentPersonNavn("12345678910", "token") } returns
                PersonNavnDto(fornavn = "Kari", mellomnavn = "Nord", etternavn = "Nordmann")

            val arbeidsforhold = arbeidsforholdService.hentArbeidsforhold("12345678910", "token")
            val forventetNavn = if (oppslagFeiler) "01010112345" else "Ola Nordmann"

            arbeidsforhold.map { it.id } shouldBe listOf("12345", "67890", "67891")
            arbeidsforhold.map { it.arbeidsgiverNavn } shouldBe listOf(forventetNavn, forventetNavn, "Kari Nord Nordmann")
            coVerify(exactly = 1) { personaliaService.hentPersonNavn("01010112345", "token") }
            coVerify(exactly = 1) { personaliaService.hentPersonNavn("12345678910", "token") }

            coEvery { personaliaService.hentPersonNavn("01010112345", "token") } returns
                PersonNavnDto(fornavn = "Per", mellomnavn = "", etternavn = "Nordmann")

            val oppdaterteArbeidsforhold = arbeidsforholdService.hentArbeidsforhold("12345678910", "token")

            oppdaterteArbeidsforhold.map { it.arbeidsgiverNavn } shouldBe
                listOf("Per Nordmann", "Per Nordmann", "Kari Nord Nordmann")
            coVerify(exactly = 2) { personaliaService.hentPersonNavn("01010112345", "token") }
            coVerify(exactly = 2) { personaliaService.hentPersonNavn("12345678910", "token") }
        }

    @Test
    fun `bruker ident som navn ved feil i personoppslag og fortsetter med neste arbeidsforhold`() =
        runBlocking {
            coEvery { aaregKlient.hentArbeidsforhold("12345678910", "token") } returns
                """
                [
                  {
                    "navArbeidsforholdId": 12345,
                    "arbeidssted": {"identer": [{"type": "FOLKEREGISTERIDENT", "ident": "01010112345"}]},
                    "ansettelsesperiode": {"startdato": "2020-01-01"}
                  },
                  {
                    "navArbeidsforholdId": 67890,
                    "arbeidssted": {"identer": [{"type": "ORGANISASJONSNUMMER", "ident": "910825518"}]},
                    "ansettelsesperiode": {"startdato": "2026-01-01"}
                  }
                ]
                """.trimIndent()
            coEvery { personaliaService.hentPersonNavn("01010112345", "token") } throws IllegalStateException("Feil i personoppslag")
            coEvery { enhetsregisterKlient.hentOrganisasjon("910825518") } returns "Arbeidsgiver"

            arbeidsforholdService.hentArbeidsforhold("12345678910", "token") shouldBe
                listOf(
                    Arbeidsforhold(
                        id = "12345",
                        arbeidsgiverIdent = "01010112345",
                        arbeidsgiverNavn = "01010112345",
                        startdato = LocalDate.of(2020, 1, 1),
                        sluttdato = null,
                    ),
                    Arbeidsforhold(
                        id = "67890",
                        arbeidsgiverIdent = "910825518",
                        arbeidsgiverNavn = "Arbeidsgiver",
                        startdato = LocalDate.of(2026, 1, 1),
                        sluttdato = null,
                    ),
                )
            coVerify(exactly = 1) { personaliaService.hentPersonNavn("01010112345", "token") }
            coVerify(exactly = 1) { enhetsregisterKlient.hentOrganisasjon("910825518") }
        }

    @Test
    fun `bruker ident som navn ved kansellering fra personoppslag`() =
        runBlocking {
            coEvery { aaregKlient.hentArbeidsforhold(any(), any()) } returns
                """
                [
                  {
                    "navArbeidsforholdId": 12345,
                    "arbeidssted": {"identer": [{"type": "FOLKEREGISTERIDENT", "ident": "01010112345"}]},
                    "ansettelsesperiode": {"startdato": "2020-01-01"}
                  }
                ]
                """.trimIndent()
            val kansellering = CancellationException("Avbrutt")
            coEvery { personaliaService.hentPersonNavn("01010112345", "token") } throws kansellering

            arbeidsforholdService.hentArbeidsforhold("12345678910", "token") shouldBe
                listOf(
                    Arbeidsforhold(
                        id = "12345",
                        arbeidsgiverIdent = "01010112345",
                        arbeidsgiverNavn = "01010112345",
                        startdato = LocalDate.of(2020, 1, 1),
                        sluttdato = null,
                    ),
                )
        }

    @Test
    fun `henter og mapper arbeidsforhold med organisasjonsnavn`() =
        runBlocking {
            coEvery { aaregKlient.hentArbeidsforhold("12345678910", "token") } returns
                """
                [
                  {
                    "navArbeidsforholdId": 12345,
                    "arbeidssted": {
                      "identer": [
                        {"type": "ANNEN_IDENT", "ident": "annen"},
                        {"type": "ORGANISASJONSNUMMER", "ident": "910825518"}
                      ]
                    },
                    "ansettelsesperiode": {
                      "startdato": "2020-01-01",
                      "sluttdato": "2025-12-31",
                      "sluttaarsak": {"kode": "arbeidstakerHarSagtOpp"}
                    },
                    "ansettelsesdetaljer": [{"arbeidstidsordning": {"kode": "ikkeSkift"}}]
                  },
                  {
                    "navArbeidsforholdId": 67890,
                    "arbeidssted": {"identer": [{"type": "ORGANISASJONSNUMMER", "ident": "910825518"}]},
                    "ansettelsesperiode": {"startdato": "2026-01-01", "sluttdato": "2026-05-31"},
                    "ansettelsesdetaljer": []
                  },
                  {
                    "navArbeidsforholdId": 67891,
                    "arbeidssted": {"identer": [{"type": "FOLKEREGISTERIDENT", "ident": "01010112345"}]},
                    "ansettelsesperiode": {"startdato": "2026-06-01", "sluttdato": null},
                    "ansettelsesdetaljer": []
                  }
                ]
                """.trimIndent()
            coEvery { enhetsregisterKlient.hentOrganisasjon("910825518") } returns "Arbeidsgiver"
            coEvery { personaliaService.hentPersonNavn("01010112345", "token") } returns
                PersonNavnDto(fornavn = "Ola", mellomnavn = "Nord", etternavn = "Nordmann")

            val arbeidsforhold = arbeidsforholdService.hentArbeidsforhold("12345678910", "token")

            arbeidsforhold.size shouldBe 3
            arbeidsforhold[0] shouldBe
                Arbeidsforhold(
                    id = "12345",
                    arbeidsgiverIdent = "910825518",
                    arbeidsgiverNavn = "Arbeidsgiver",
                    startdato = LocalDate.of(2020, 1, 1),
                    sluttdato = LocalDate.of(2025, 12, 31),
                )
            arbeidsforhold[1] shouldBe
                Arbeidsforhold(
                    id = "67890",
                    arbeidsgiverIdent = "910825518",
                    arbeidsgiverNavn = "Arbeidsgiver",
                    startdato = LocalDate.of(2026, 1, 1),
                    sluttdato = LocalDate.of(2026, 5, 31),
                )
            arbeidsforhold[2] shouldBe
                Arbeidsforhold(
                    id = "67891",
                    arbeidsgiverIdent = "01010112345",
                    arbeidsgiverNavn = "Ola Nord Nordmann",
                    startdato = LocalDate.of(2026, 6, 1),
                    sluttdato = null,
                )
            coVerify(exactly = 1) { aaregKlient.hentArbeidsforhold("12345678910", "token") }
            coVerify(exactly = 1) { enhetsregisterKlient.hentOrganisasjon("910825518") }
            coVerify(exactly = 1) { enhetsregisterKlient.hentOrganisasjon(any()) }
            coVerify(exactly = 1) { personaliaService.hentPersonNavn("01010112345", "token") }
        }

    @Test
    fun `gjenbruker tomt organisasjonsnavn per forespørsel men gjør nytt oppslag ved neste forespørsel`() =
        runBlocking {
            coEvery { aaregKlient.hentArbeidsforhold(any(), any()) } returns
                """
                [
                  {
                    "navArbeidsforholdId": 12345,
                    "arbeidssted": {"identer": [{"type": "ORGANISASJONSNUMMER", "ident": "910825518"}]},
                    "ansettelsesperiode": {"startdato": "2020-01-01"}
                  },
                  {
                    "navArbeidsforholdId": 67890,
                    "arbeidssted": {"identer": [{"type": "ORGANISASJONSNUMMER", "ident": "910825518"}]},
                    "ansettelsesperiode": {"startdato": "2026-01-01"}
                  }
                ]
                """.trimIndent()
            coEvery { enhetsregisterKlient.hentOrganisasjon("910825518") } returns ""

            val arbeidsforhold = arbeidsforholdService.hentArbeidsforhold("12345678910", "token")

            arbeidsforhold.map { it.arbeidsgiverNavn } shouldBe listOf("910825518", "910825518")
            coVerify(exactly = 1) { enhetsregisterKlient.hentOrganisasjon("910825518") }

            coEvery { enhetsregisterKlient.hentOrganisasjon("910825518") } returns "Arbeidsgiver"

            val oppdaterteArbeidsforhold = arbeidsforholdService.hentArbeidsforhold("12345678910", "token")

            oppdaterteArbeidsforhold.map { it.arbeidsgiverNavn } shouldBe listOf("Arbeidsgiver", "Arbeidsgiver")
            coVerify(exactly = 2) { enhetsregisterKlient.hentOrganisasjon("910825518") }
        }

    @Test
    fun `returnerer en tom liste når AAREG ikke har registrerte arbeidsforhold`() =
        runBlocking {
            coEvery { aaregKlient.hentArbeidsforhold(any(), any()) } returns "[]"

            arbeidsforholdService.hentArbeidsforhold("12345678910", "token") shouldBe emptyList()
            coVerify(exactly = 0) { enhetsregisterKlient.hentOrganisasjon(any()) }
            coVerify(exactly = 0) { personaliaService.hentPersonNavn(any(), any()) }
        }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "{}",
            """{"identer": []}""",
            """{"identer": [{"type": "ANNEN_IDENT", "ident": "annen"}]}""",
        ],
    )
    fun `beholder arbeidsforhold uten gyldig ident uten oppslag i Enhetsregisteret`(arbeidssted: String) =
        runBlocking {
            coEvery { aaregKlient.hentArbeidsforhold(any(), any()) } returns
                """
                [
                  {
                    "navArbeidsforholdId": 12345,
                    "arbeidssted": $arbeidssted,
                    "ansettelsesperiode": {"startdato": "2020-01-01"}
                  }
                ]
                """.trimIndent()

            arbeidsforholdService.hentArbeidsforhold("12345678910", "token") shouldBe
                listOf(
                    Arbeidsforhold(
                        id = "12345",
                        arbeidsgiverIdent = "",
                        arbeidsgiverNavn = "",
                        startdato = LocalDate.of(2020, 1, 1),
                        sluttdato = null,
                    ),
                )
            coVerify(exactly = 0) { enhetsregisterKlient.hentOrganisasjon(any()) }
            coVerify(exactly = 0) { personaliaService.hentPersonNavn(any(), any()) }
        }

    @Test
    fun `henter navn på privat arbeidsgiver uten oppslag i Enhetsregisteret`() =
        runBlocking {
            coEvery { aaregKlient.hentArbeidsforhold(any(), any()) } returns
                """
                [
                  {
                    "navArbeidsforholdId": 12345,
                    "arbeidssted": {
                      "type": "Person",
                      "identer": [{"type": "FOLKEREGISTERIDENT", "ident": "12345678910"}]
                    },
                    "ansettelsesperiode": {"startdato": "2020-01-01"},
                    "ansettelsesdetaljer": []
                  }
                ]
                """.trimIndent()
            coEvery { personaliaService.hentPersonNavn("12345678910", "token") } returns
                PersonNavnDto(fornavn = "Kari", mellomnavn = "Nord", etternavn = "Nordmann")

            arbeidsforholdService.hentArbeidsforhold("12345678910", "token") shouldBe
                listOf(
                    Arbeidsforhold(
                        id = "12345",
                        arbeidsgiverIdent = "12345678910",
                        arbeidsgiverNavn = "Kari Nord Nordmann",
                        startdato = LocalDate.of(2020, 1, 1),
                        sluttdato = null,
                    ),
                )
            coVerify(exactly = 0) { enhetsregisterKlient.hentOrganisasjon(any()) }
            coVerify(exactly = 1) { personaliaService.hentPersonNavn("12345678910", "token") }
        }
}
