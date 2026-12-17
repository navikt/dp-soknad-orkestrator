package no.nav.dagpenger.soknad.orkestrator.arbeidsforhold

import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test

class ArbeidsforholdServiceTest {
    private val osloTidssone = ZoneId.of("Europe/Oslo")
    private val fastKlokke =
        Clock.fixed(
            LocalDate
                .of(2026, 6, 15)
                .atStartOfDay(osloTidssone)
                .toInstant(),
            osloTidssone,
        )
    private val aaregKlient = mockk<AaregKlient>()
    private val enhetsregisterKlient = mockk<EnhetsregisterKlient>()
    private val arbeidsforholdService = ArbeidsforholdService(aaregKlient, enhetsregisterKlient, fastKlokke)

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
                    arbeidsgiverNavn = "01010112345",
                    startdato = LocalDate.of(2026, 6, 1),
                    sluttdato = null,
                )
            coVerify(exactly = 1) { aaregKlient.hentArbeidsforhold("12345678910", "token") }
            coVerify(exactly = 1) { enhetsregisterKlient.hentOrganisasjon("910825518") }
            coVerify(exactly = 1) { enhetsregisterKlient.hentOrganisasjon(any()) }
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
        }

    @Test
    fun `beholder arbeidsforhold hos privatperson uten oppslag i Enhetsregisteret`() =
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

            arbeidsforholdService.hentArbeidsforhold("12345678910", "token") shouldBe
                listOf(
                    Arbeidsforhold(
                        id = "12345",
                        arbeidsgiverIdent = "12345678910",
                        arbeidsgiverNavn = "12345678910",
                        startdato = LocalDate.of(2020, 1, 1),
                        sluttdato = null,
                    ),
                )
            coVerify(exactly = 0) { enhetsregisterKlient.hentOrganisasjon(any()) }
        }

    @Test
    fun `filtrerer bort arbeidsforhold avsluttet for mer enn 36 måneder siden før oppslag i Enhetsregisteret`() =
        runBlocking {
            coEvery { aaregKlient.hentArbeidsforhold("12345678910", "token") } returns
                """
                [
                  {
                    "navArbeidsforholdId": 1,
                    "arbeidssted": {"identer": [{"type": "ORGANISASJONSNUMMER", "ident": "999999999"}]},
                    "ansettelsesperiode": {"startdato": "2018-01-01", "sluttdato": "2023-06-14"}
                  },
                  {
                    "navArbeidsforholdId": 6,
                    "arbeidssted": {},
                    "ansettelsesperiode": {"sluttdato": "2020-01-01"}
                  },
                  {
                    "navArbeidsforholdId": 2,
                    "arbeidssted": {"identer": [{"type": "ORGANISASJONSNUMMER", "ident": "910825518"}]},
                    "ansettelsesperiode": {"startdato": "2018-01-01", "sluttdato": "2023-06-15"}
                  },
                  {
                    "navArbeidsforholdId": 3,
                    "arbeidssted": {"identer": [{"type": "ORGANISASJONSNUMMER", "ident": "910825518"}]},
                    "ansettelsesperiode": {"startdato": "2015-05-01"}
                  },
                  {
                    "navArbeidsforholdId": 4,
                    "arbeidssted": {"identer": [{"type": "ORGANISASJONSNUMMER", "ident": "910825518"}]},
                    "ansettelsesperiode": {"startdato": "2016-03-01", "sluttdato": null}
                  },
                  {
                    "navArbeidsforholdId": 5,
                    "arbeidssted": {"identer": [{"type": "ORGANISASJONSNUMMER", "ident": "910825518"}]},
                    "ansettelsesperiode": {"startdato": "2020-01-01", "sluttdato": "2026-12-31"}
                  }
                ]
                """.trimIndent()
            coEvery { enhetsregisterKlient.hentOrganisasjon("910825518") } returns "Arbeidsgiver"

            val arbeidsforhold = arbeidsforholdService.hentArbeidsforhold("12345678910", "token")

            arbeidsforhold shouldBe
                listOf(
                    Arbeidsforhold(
                        id = "2",
                        arbeidsgiverIdent = "910825518",
                        arbeidsgiverNavn = "Arbeidsgiver",
                        startdato = LocalDate.of(2018, 1, 1),
                        sluttdato = LocalDate.of(2023, 6, 15),
                    ),
                    Arbeidsforhold(
                        id = "3",
                        arbeidsgiverIdent = "910825518",
                        arbeidsgiverNavn = "Arbeidsgiver",
                        startdato = LocalDate.of(2015, 5, 1),
                        sluttdato = null,
                    ),
                    Arbeidsforhold(
                        id = "4",
                        arbeidsgiverIdent = "910825518",
                        arbeidsgiverNavn = "Arbeidsgiver",
                        startdato = LocalDate.of(2016, 3, 1),
                        sluttdato = null,
                    ),
                    Arbeidsforhold(
                        id = "5",
                        arbeidsgiverIdent = "910825518",
                        arbeidsgiverNavn = "Arbeidsgiver",
                        startdato = LocalDate.of(2020, 1, 1),
                        sluttdato = LocalDate.of(2026, 12, 31),
                    ),
                )
            coVerify(exactly = 0) { enhetsregisterKlient.hentOrganisasjon("999999999") }
            coVerify(exactly = 1) { enhetsregisterKlient.hentOrganisasjon("910825518") }
        }
}
