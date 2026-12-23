package br.com.dgcar.catalog.domain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Avalia uma reserva sem alterar o estoque. Persistência e concorrência pertencem à aplicação. */
public final class ReservaIntegral {
    private ReservaIntegral() {}

    public record Item(long pecaId, int quantidade) {
        public Item {
            if (pecaId <= 0 || quantidade <= 0) {
                throw new IllegalArgumentException("Peça e quantidade devem ser positivas");
            }
        }
    }

    public record Resultado(Map<Long, Integer> itens, List<Long> indisponiveis) {
        public Resultado {
            itens = Map.copyOf(itens);
            indisponiveis = List.copyOf(indisponiveis);
        }

        public boolean disponivel() {
            return indisponiveis.isEmpty();
        }
    }

    public static Resultado avaliar(List<Item> solicitados, Map<Long, Integer> disponivel) {
        Objects.requireNonNull(solicitados, "solicitados");
        Objects.requireNonNull(disponivel, "disponivel");
        if (solicitados.isEmpty()) {
            throw new IllegalArgumentException("Informe ao menos uma peça");
        }
        Map<Long, Integer> totais = new LinkedHashMap<>();
        for (Item item : solicitados) {
            Objects.requireNonNull(item, "item");
            totais.merge(item.pecaId(), item.quantidade(), Math::addExact);
        }
        List<Long> faltantes = new ArrayList<>();
        for (var entrada : totais.entrySet()) {
            Integer quantidade = disponivel.get(entrada.getKey());
            if (quantidade != null && quantidade < 0) {
                throw new IllegalArgumentException("Estoque disponível não pode ser negativo");
            }
            if (quantidade == null || quantidade < entrada.getValue()) {
                faltantes.add(entrada.getKey());
            }
        }
        return new Resultado(faltantes.isEmpty() ? totais : Map.of(), faltantes);
    }
}
