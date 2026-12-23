package br.com.dgcar.catalog.domain;

import java.util.Objects;
import java.util.UUID;

/** Identifica a Saga e permite relacionar eventos entre serviços. */
public record ContextoSaga(UUID sagaId, String correlationId, UUID causationId) {
    public ContextoSaga {
        Objects.requireNonNull(sagaId, "sagaId");
        if (correlationId == null || correlationId.isBlank() || correlationId.length() > 128)
            throw new IllegalArgumentException("correlationId deve conter entre 1 e 128 caracteres");
    }
}
