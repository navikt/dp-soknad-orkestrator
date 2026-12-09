package no.nav.dagpenger.soknad.orkestrator.arbeidsforhold

import java.time.LocalDate

data class Arbeidsforhold(
    val id: String,
    val arbeidsgiverIdent: String,
    var arbeidsgiverNavn: String? = "",
    val startdato: LocalDate,
    val sluttdato: LocalDate?,
)
