package no.nav.dagpenger.soknad.orkestrator.personalia

class PersonaliaService(
    val personService: PersonService,
    val kontonummerService: KontonummerService,
) {
    suspend fun hentPersonalia(
        fnr: String,
        subjectToken: String,
    ): PersonaliaDto =
        PersonaliaDto(
            person = personService.hentPerson(fnr, subjectToken),
            kontonummer = kontonummerService.hentKontonummer(subjectToken).kontonummer,
        )

    suspend fun hentPersonNavn(
        fnr: String,
        subjectToken: String,
    ): PersonNavnDto = personService.hentPersonNavn(fnr, subjectToken)
}
