package com.fiap.mekano.supplies.infrastructure.postgres;

import io.quarkus.test.junit.QuarkusTestProfile;

import java.util.Map;

/** Troca H2 por PostgreSQL e aplica o Flyway completo (inclui db/migration-postgresql/V12). */
public class PostgresRealProfile implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of(
                "quarkus.datasource.db-kind", "postgresql",
                "quarkus.hibernate-orm.database.generation", "none",
                "quarkus.flyway.migrate-at-start", "true",
                "quarkus.flyway.locations", "classpath:db/migration,classpath:db/migration-postgresql");
    }
}
