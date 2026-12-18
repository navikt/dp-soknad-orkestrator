package no.nav.dagpenger.soknad.orkestrator

import com.github.navikt.tbd_libs.rapids_and_rivers_api.RapidsConnection
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.serialization.jackson3.jackson
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import no.dagpenger.stpeter.plugin.StPeterConfig
import no.dagpenger.stpeter.plugin.StPeterPlugin
import no.nav.dagpenger.pdl.createPersonOppslag
import no.nav.dagpenger.pdl.createPersonOppslagBolk
import no.nav.dagpenger.soknad.orkestrator.Configuration.azureAdClient
import no.nav.dagpenger.soknad.orkestrator.Configuration.tokenXClient
import no.nav.dagpenger.soknad.orkestrator.PostgresDataSourceBuilder.dataSource
import no.nav.dagpenger.soknad.orkestrator.PostgresDataSourceBuilder.runMigration
import no.nav.dagpenger.soknad.orkestrator.api.auth.AuthFactory.azureAd
import no.nav.dagpenger.soknad.orkestrator.api.auth.AuthFactory.azureAdMaskin
import no.nav.dagpenger.soknad.orkestrator.api.auth.AuthFactory.tokenX
import no.nav.dagpenger.soknad.orkestrator.api.rotApi
import no.nav.dagpenger.soknad.orkestrator.arbeidsforhold.AaregKlient
import no.nav.dagpenger.soknad.orkestrator.arbeidsforhold.ArbeidsforholdService
import no.nav.dagpenger.soknad.orkestrator.arbeidsforhold.EnhetsregisterKlient
import no.nav.dagpenger.soknad.orkestrator.arbeidsforhold.arbeidsforholdApi
import no.nav.dagpenger.soknad.orkestrator.barn.BarnService
import no.nav.dagpenger.soknad.orkestrator.barn.barnApi
import no.nav.dagpenger.soknad.orkestrator.behov.BehovMottak
import no.nav.dagpenger.soknad.orkestrator.behov.BehovløserFactory
import no.nav.dagpenger.soknad.orkestrator.behov.SynkronBehovløser
import no.nav.dagpenger.soknad.orkestrator.behov.SøknadsdataBehovMottak
import no.nav.dagpenger.soknad.orkestrator.behov.api.behovApi
import no.nav.dagpenger.soknad.orkestrator.config.configure
import no.nav.dagpenger.soknad.orkestrator.opplysning.SaksbehandlerBarnRepositoryPostgres
import no.nav.dagpenger.soknad.orkestrator.opplysning.landApi
import no.nav.dagpenger.soknad.orkestrator.personalia.KontonummerService
import no.nav.dagpenger.soknad.orkestrator.personalia.PersonService
import no.nav.dagpenger.soknad.orkestrator.personalia.PersonaliaService
import no.nav.dagpenger.soknad.orkestrator.personalia.personaliaApi
import no.nav.dagpenger.soknad.orkestrator.quizOpplysning.db.QuizOpplysningRepositoryPostgres
import no.nav.dagpenger.soknad.orkestrator.saf.SafKlient
import no.nav.dagpenger.soknad.orkestrator.søknad.ManuellSøknadService
import no.nav.dagpenger.soknad.orkestrator.søknad.SøknadService
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadPersonaliaRepository
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadRepository
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadStatusRepository
import no.nav.dagpenger.soknad.orkestrator.søknad.jobb.RekjørJournalføringForSøknaderJobb
import no.nav.dagpenger.soknad.orkestrator.søknad.jobb.SlettSøknaderSomErPåbegyntOgIkkeOppdatertPå7DagerJobb
import no.nav.dagpenger.soknad.orkestrator.søknad.melding.MeldingOmSøknadKlarTilJournalføringMottak
import no.nav.dagpenger.soknad.orkestrator.søknad.mottak.MeldingOmEttersendingMottak
import no.nav.dagpenger.soknad.orkestrator.søknad.mottak.SøknadPdfGenerertOgMellomlagretMottak
import no.nav.dagpenger.soknad.orkestrator.søknad.mottak.SøknadPdfOgVedleggJournalførtMottak
import no.nav.dagpenger.soknad.orkestrator.søknad.mottak.SøknadSlettetMottak
import no.nav.dagpenger.soknad.orkestrator.søknad.mottak.SøknadsbehandlingFerdigMottak
import no.nav.dagpenger.soknad.orkestrator.søknad.pdf.PdfPayloadService
import no.nav.dagpenger.soknad.orkestrator.søknad.saksbehandlerSøknadApi
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.SeksjonRepository
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.SeksjonService
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.seksjonApi
import no.nav.dagpenger.soknad.orkestrator.søknad.søknadApi
import no.nav.helse.rapids_rivers.RapidApplication
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.name

internal class ApplicationBuilder(
    configuration: Map<String, String>,
) : RapidsConnection.StatusListener {
    private companion object {
        private val logger = KotlinLogging.logger {}
    }

    private val quizOpplysningRepositoryPostgres = QuizOpplysningRepositoryPostgres(dataSource)
    private val søknadRepository =
        SøknadRepository(
            dataSource = dataSource,
            quizOpplysningRepository = quizOpplysningRepositoryPostgres,
        )
    private val søknadStatusRepository = SøknadStatusRepository(dataSource)
    private val søknadPersonaliaRepository = SøknadPersonaliaRepository(dataSource)

    private val seksjonRepository = SeksjonRepository(dataSource, søknadRepository)
    private val søknadService: SøknadService =
        SøknadService(
            søknadRepository = søknadRepository,
            søknadPersonaliaRepository = søknadPersonaliaRepository,
            seksjonRepository = seksjonRepository,
        )
    private val seksjonService = SeksjonService(seksjonRepository, søknadRepository, søknadService)
    private val personaliaService =
        PersonaliaService(
            personService =
                PersonService(
                    personOppslag = createPersonOppslag(url = Configuration.pdlApiUrl),
                    tokenProvider = tokenXClient(audience = Configuration.pdlApiUserScope),
                ),
            kontonummerService =
                KontonummerService(
                    kontoRegisterUrl = Configuration.personKontoRegisterUrl,
                    tokenProvider = tokenXClient(audience = Configuration.personKontoRegisterScope),
                ),
        )
    private val barnService =
        BarnService(
            personOppslagBolk = createPersonOppslagBolk(url = Configuration.pdlApiUrl),
            tokenProvider = {
                azureAdClient
                    .clientCredentials(
                        scope = Configuration.pdlApiSystemScope,
                    ).access_token ?: throw RuntimeException("Kunne ikke hente token")
            },
        )

    // Manuell registrering av papirsøknad (saksbehandler). Personoppslag for vilkårlig ident gjøres med maskintoken,
    // samme mønster som BarnService. Tilgang til personen sjekkes av St. Peter (Tilgangsmaskinen) med saksbehandlers OBO-token.
    // StPeterConfig() leser miljøvariablene ved konstruksjon og feiler ved oppstart hvis noen mangler.
    private val stPeter = StPeterPlugin(config = StPeterConfig())
    private val manuellSøknadService = ManuellSøknadService(søknadRepository, søknadService)
    private val saksbehandlerPersonService =
        PersonService(
            personOppslag = createPersonOppslag(url = Configuration.pdlApiUrl),
            tokenProvider = { _ ->
                azureAdClient
                    .clientCredentials(
                        scope = Configuration.pdlApiSystemScope,
                    ).access_token ?: throw RuntimeException("Kunne ikke hente token")
            },
        )
    private val aaregKlient: AaregKlient =
        AaregKlient(
            aaregUrl = Configuration.aaregUrl,
            tokenProvider = tokenXClient(audience = Configuration.aaregAudience),
        )

    private val enhetsregisterKlient: EnhetsregisterKlient =
        EnhetsregisterKlient(
            enhetsregisterUrl = Configuration.enhetsregisteretUrl,
        )
    private val arbeidsforholdService =
        ArbeidsforholdService(
            aaregKlient = aaregKlient,
            enhetsregisterKlient = enhetsregisterKlient,
        )

    private val saksbehandlerBarnRepository = SaksbehandlerBarnRepositoryPostgres(dataSource)

    private val rapidsConnection =
        RapidApplication
            .create(
                configuration,
                builder = {
                    withKtorModule {
                        install(ContentNegotiation) {
                            jackson { configure() }
                        }
                        install(Authentication) {
                            jwt("azureAd") {
                                azureAd()
                            }
                            jwt("tokenX") {
                                tokenX()
                            }
                            jwt("azureAd-maskin") {
                                azureAdMaskin()
                            }
                        }
                        rotApi()
                        arbeidsforholdApi(arbeidsforholdService)
                        søknadApi(søknadService, seksjonService)
                        seksjonApi(seksjonService)
                        personaliaApi(personaliaService)
                        barnApi(barnService)
                        saksbehandlerSøknadApi(
                            manuellSøknadService = manuellSøknadService,
                            søknadService = søknadService,
                            seksjonService = seksjonService,
                            personService = saksbehandlerPersonService,
                            barnService = barnService,
                            stPeter = stPeter,
                        )
                        landApi()
                        behovApi(SynkronBehovløser(quizOpplysningRepositoryPostgres, seksjonRepository, søknadRepository))
                    }
                },
            ).also { rapidsConnection ->
                søknadService.setRapidsConnection(rapidsConnection)
                seksjonService.setRapidsConnection(rapidsConnection)
                manuellSøknadService.setRapidsConnection(rapidsConnection)
                MeldingOmSøknadKlarTilJournalføringMottak(
                    rapidsConnection,
                    søknadRepository,
                    seksjonRepository,
                    PdfPayloadService(søknadRepository, søknadPersonaliaRepository, seksjonRepository),
                    søknadService,
                )
                SøknadPdfGenerertOgMellomlagretMottak(rapidsConnection, søknadService, seksjonService)
                SøknadPdfOgVedleggJournalførtMottak(rapidsConnection, søknadRepository)
                BehovMottak(
                    rapidsConnection = rapidsConnection,
                    behovløserFactory =
                        BehovløserFactory(
                            rapidsConnection,
                            QuizOpplysningRepositoryPostgres(dataSource),
                            seksjonRepository,
                            søknadRepository,
                            saksbehandlerBarnRepository,
                        ),
                    søknadService = søknadService,
                )
                SøknadsdataBehovMottak(
                    rapidsConnection,
                    QuizOpplysningRepositoryPostgres(dataSource),
                    seksjonRepository,
                    søknadRepository,
                    SafKlient(
                        azureAdClient = azureAdClient,
                        safUrl = Configuration.safUrl,
                        safScope = Configuration.safScope,
                    ),
                )
                SøknadSlettetMottak(rapidsConnection, søknadService)
                MeldingOmEttersendingMottak(rapidsConnection, søknadRepository, seksjonRepository, søknadService)
                SøknadsbehandlingFerdigMottak(
                    rapidsConnection,
                    søknadRepository,
                    søknadStatusRepository,
                )
            }

    init {
        rapidsConnection.register(this)
    }

    internal fun start() {
        rapidsConnection.start()
    }

    override fun onStartup(rapidsConnection: RapidsConnection) {
        logger.info { "Starter dp-soknad-orkestrator" }
        Database
            .connect(datasource = dataSource)
            .also {
                logger.info { "Koblet til database ${it.name}}" }
                runMigration()
            }
        SlettSøknaderSomErPåbegyntOgIkkeOppdatertPå7DagerJobb.startFixedRateTimer(søknadService)
        RekjørJournalføringForSøknaderJobb.startEngangsJobb(rapidsConnection, søknadRepository)
    }
}
