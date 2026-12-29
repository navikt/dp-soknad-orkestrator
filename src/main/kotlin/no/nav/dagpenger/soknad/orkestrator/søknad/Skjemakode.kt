package no.nav.dagpenger.soknad.orkestrator.søknad

/** Tittel for skjemakoden fra [SøknadService.finnSkjemaKode]. Ukjente koder gir «Søknad om dagpenger». */
internal fun hentTittelForSkjemaKode(skjemakode: String) =
    when (skjemakode) {
        "04-16.04" -> "Søknad om gjenopptak av dagpenger ved permittering"
        "04-01.04" -> "Søknad om dagpenger ved permittering"
        "04-16.03" -> "Søknad om gjenopptak av dagpenger"
        "04-01.03" -> "Søknad om dagpenger (ikke permittert)"
        else -> "Søknad om dagpenger"
    }
