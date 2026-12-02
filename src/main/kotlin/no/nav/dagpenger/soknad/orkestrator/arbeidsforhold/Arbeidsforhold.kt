package no.nav.dagpenger.soknad.orkestrator.arbeidsforhold

import com.fasterxml.jackson.annotation.JsonProperty
import java.time.LocalDate

data class ArbeidsforholdResponse(
    @get:JsonProperty("id")
    val id: String,
    @get:JsonProperty("startdato")
    val startdato: LocalDate,
    @get:JsonProperty("sluttdato")
    val sluttdato: LocalDate? = null,
    @get:JsonProperty("sluttårsak")
    val sluttårsak: String? = null,
    @get:JsonProperty("arbeidstidsordning")
    val arbeidstidsordning: String,
    @get:JsonProperty("organisasjonsnavn")
    val organisasjonsnavn: String? = null,
)

data class Permittering(
    val kode: String,
    val startdato: LocalDate,
    val prosent: Double,
)

data class Arbeidsforhold(
    val id: String,
    val organisasjonsnummer: String?,
    var organisasjonsnavn: String? = "",
    val startdato: LocalDate,
    val sluttdato: LocalDate?,
    val sluttårsak: String?,
    val arbeidstidsordning: String,
    val permitteringer: List<Permittering> = emptyList(),
) {
    internal fun toResponse(organisasjonsnavn: String?) =
        ArbeidsforholdResponse(
            id = id,
            startdato = startdato,
            sluttdato = sluttdato,
            sluttårsak = sluttårsak,
            arbeidstidsordning = arbeidstidsordning,
            organisasjonsnavn = organisasjonsnavn,
        )
}
