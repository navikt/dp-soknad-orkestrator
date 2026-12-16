package no.nav.dagpenger.soknad.orkestrator.api.auth

import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.server.application.ApplicationCall

/**
 * Tilgangskontroll for saksbehandlere som registrerer papirsøknader på vegne av en person.
 *
 * 🔴 RØD SONE: Dette er bare en stub. Tilgangskontrollen skal implementeres og kvalitetssikres av en utvikler,
 * ikke av KI. Stubben feiler lukket i prod-gcp og slipper gjennom ellers (dev, lokalt og test).
 */
class SaksbehandlerTilgang(
    private val clusterName: String? = System.getenv("NAIS_CLUSTER_NAME"),
) {
    private companion object {
        private val logg = KotlinLogging.logger {}
        private const val PROD_CLUSTER = "prod-gcp"
    }

    /**
     * Returnerer true hvis saksbehandleren i [call] har tilgang til personen med [ident].
     * Kalleren skal svare 403 Forbidden når denne returnerer false.
     */
    fun sjekkTilgang(
        call: ApplicationCall,
        ident: String,
    ): Boolean {
        // (a) Saksbehandlergruppe
        // TODO rød sone: Sjekk eksplisitt at tokenet har en av saksbehandlergruppene og svar 403 hvis ikke.
        //  I dag avviser Azure-provideren "azureAd" (AuthFactory.azureAd) tokens uten gruppen
        //  Configuration.Grupper.saksbehandler allerede under autentisering, men med 401, ikke 403.
        //  Avklar hvilke grupper som skal gi tilgang (f.eks. egen gruppe for papirsøknad) og forventet statuskode.

        // (b) Tilgang til personen
        // TODO rød sone: Sjekk tilgang til personen før data vises eller endres:
        //  - adressebeskyttelse (strengt fortrolig, strengt fortrolig utland, fortrolig) mot saksbehandlerens grupper
        //  - skjerming (skjermede personer / egne ansatte) mot saksbehandlerens grupper
        //  - at saksbehandler ikke behandler seg selv eller nærstående
        //  Vurder å bruke en felles tilgangstjeneste (f.eks. populasjonstilgangskontroll) i stedet for egne oppslag.
        return tilgangTilPersonStub(call, ident)
    }

    @Suppress("UNUSED_PARAMETER")
    private fun tilgangTilPersonStub(
        call: ApplicationCall,
        ident: String,
    ): Boolean {
        // TODO rød sone: Erstatt hele denne stubben med ekte tilgangskontroll.
        if (clusterName == PROD_CLUSTER) {
            logg.warn { "Tilgangskontroll for saksbehandler er ikke implementert. Avviser forespørselen i $PROD_CLUSTER." }
            return false
        }
        return true
    }
}
