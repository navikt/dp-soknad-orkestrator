package no.nav.dagpenger.soknad.orkestrator.arbeidsforhold

import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import kotlin.test.Test

class ArbeidsforholdServiceTest {
    private val aaregKlient = mockk<AaregKlient>()
    private val enhetsregisterKlient = mockk<EnhetsregisterKlient>()
    private val arbeidsforholdService = ArbeidsforholdService(aaregKlient, enhetsregisterKlient)

    @Test
    fun `henter og mapper arbeidsforhold med organisasjonsnavn og permitteringer`() =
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
                    "ansettelsesdetaljer": [{"arbeidstidsordning": {"kode": "ikkeSkift"}}],
                    "permitteringer": [
                      {"type": {"kode": "permittering"}, "startdato": "2025-01-01", "prosent": 50.0}
                    ]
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
            coVerify(exactly = 2) { enhetsregisterKlient.hentOrganisasjon("910825518") }
        }

    @Test
    fun `returnerer en tom liste når AAREG ikke har registrerte arbeidsforhold`() =
        runBlocking {
            coEvery { aaregKlient.hentArbeidsforhold(any(), any()) } returns "[]"

            arbeidsforholdService.hentArbeidsforhold("12345678910", "token") shouldBe emptyList()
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
}
