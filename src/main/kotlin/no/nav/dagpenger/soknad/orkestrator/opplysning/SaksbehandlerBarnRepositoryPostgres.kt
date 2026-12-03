package no.nav.dagpenger.soknad.orkestrator.opplysning

import no.nav.dagpenger.soknad.orkestrator.config.objectMapper
import no.nav.dagpenger.soknad.orkestrator.quizOpplysning.datatyper.BarnSvar
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import tools.jackson.module.kotlin.readValue
import java.util.UUID
import javax.sql.DataSource

class SaksbehandlerBarnRepositoryPostgres(
    dataSource: DataSource,
) : SaksbehandlerBarnRepository {
    val database = Database.connect(dataSource)

    override fun hentBarn(søknadId: UUID): List<BarnSvar>? =
        transaction {
            SaksbehandlerBarnTabell
                .selectAll()
                .where { SaksbehandlerBarnTabell.søknadId eq søknadId }
                .orderBy(SaksbehandlerBarnTabell.opprettet to SortOrder.DESC, SaksbehandlerBarnTabell.id to SortOrder.DESC)
                .limit(1)
                .firstOrNull()
                ?.let { row ->
                    objectMapper.readValue<List<BarnSvar>>(row[SaksbehandlerBarnTabell.barn])
                }
        }
}
