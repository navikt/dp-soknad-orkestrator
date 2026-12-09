package no.nav.dagpenger.soknad.orkestrator.arbeidsforhold

import io.kotest.matchers.shouldBe
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ResponseException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.Test
import kotlin.test.assertFailsWith

class EnhetsregisterKlientTest {
    @Test
    fun `henter underenhet uten oppslag på hovedenhet`() =
        runBlocking<Unit> {
            val stier = mutableListOf<String>()
            val respons = """{"organisasjonsnummer":"910825518","navn":"Arbeidssted"}"""
            val klient =
                EnhetsregisterKlient(
                    enhetsregisterUrl = "http://localhost",
                    httpKlient =
                        httpClient(
                            MockEngine {
                                stier.add(it.url.encodedPath)
                                respond(respons)
                            },
                        ),
                )

            klient.hentEnhet("910825518") shouldBe respons
            stier shouldBe listOf("/api/underenheter/910825518")
        }

    @Test
    fun `henter hovedenhet når underenhet ikke finnes`() =
        runBlocking<Unit> {
            val stier = mutableListOf<String>()
            val respons = """{"organisasjonsnummer":"910825518","navn":"Arbeidsgiver"}"""
            val klient =
                EnhetsregisterKlient(
                    enhetsregisterUrl = "http://localhost",
                    httpKlient =
                        httpClient(
                            MockEngine {
                                stier.add(it.url.encodedPath)
                                when (it.url.encodedPath) {
                                    "/api/underenheter/910825518" -> respond("", HttpStatusCode.NotFound)
                                    "/api/enheter/910825518" -> respond(respons)
                                    else -> error("Uventet sti: ${it.url.encodedPath}")
                                }
                            },
                        ),
                )

            klient.hentEnhet("910825518") shouldBe respons
            stier shouldBe listOf("/api/underenheter/910825518", "/api/enheter/910825518")
        }

    @ParameterizedTest
    @ValueSource(ints = [400, 403, 500, 503])
    fun `propagerer andre feil uten oppslag på hovedenhet`(statuskode: Int) =
        runBlocking<Unit> {
            val stier = mutableListOf<String>()
            val status = HttpStatusCode.fromValue(statuskode)
            val klient =
                EnhetsregisterKlient(
                    enhetsregisterUrl = "http://localhost",
                    httpKlient =
                        httpClient(
                            MockEngine {
                                stier.add(it.url.encodedPath)
                                respond("", status)
                            },
                        ),
                )

            val feil = assertFailsWith<ResponseException> { klient.hentEnhet("910825518") }

            feil.response.status shouldBe status
            stier shouldBe listOf("/api/underenheter/910825518")
        }
}
