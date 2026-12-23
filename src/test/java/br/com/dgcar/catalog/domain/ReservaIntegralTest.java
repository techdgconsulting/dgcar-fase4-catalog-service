package br.com.dgcar.catalog.domain;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static br.com.dgcar.catalog.domain.ReservaIntegral.Item;
import static org.junit.jupiter.api.Assertions.*;

class ReservaIntegralTest {
    @Test void confirmaTodosOsItensQuandoHaEstoque() {
        var resultado = ReservaIntegral.avaliar(List.of(new Item(1, 2), new Item(2, 1)), Map.of(1L, 2, 2L, 3));
        assertTrue(resultado.disponivel());
        assertEquals(Map.of(1L, 2, 2L, 1), resultado.itens());
    }

    @Test void indisponibilidadeDeUmItemImpedeReservaDeTodos() {
        var resultado = ReservaIntegral.avaliar(List.of(new Item(1, 2), new Item(2, 4)), Map.of(1L, 9, 2L, 3));
        assertFalse(resultado.disponivel());
        assertTrue(resultado.itens().isEmpty());
        assertEquals(List.of(2L), resultado.indisponiveis());
    }

    @Test void somaItensRepetidosAntesDeCompararDisponibilidade() {
        var resultado = ReservaIntegral.avaliar(List.of(new Item(1, 2), new Item(1, 2)), Map.of(1L, 3));
        assertFalse(resultado.disponivel());
        assertTrue(resultado.itens().isEmpty());
    }

    @Test void pecaAusenteEhIndisponivel() {
        assertEquals(List.of(7L), ReservaIntegral.avaliar(List.of(new Item(7, 1)), Map.of()).indisponiveis());
    }

    @Test void rejeitaEntradasInvalidas() {
        assertThrows(IllegalArgumentException.class, () -> new Item(0, 1));
        assertThrows(IllegalArgumentException.class, () -> new Item(1, 0));
        assertThrows(IllegalArgumentException.class, () -> ReservaIntegral.avaliar(List.of(), Map.of()));
        assertThrows(IllegalArgumentException.class, () -> ReservaIntegral.avaliar(List.of(new Item(1, 1)), Map.of(1L, -1)));
    }

    @Test void naoAceitaEstouroNaSomaDeItens() {
        assertThrows(ArithmeticException.class, () -> ReservaIntegral.avaliar(
                List.of(new Item(1, Integer.MAX_VALUE), new Item(1, 1)), Map.of(1L, Integer.MAX_VALUE)));
    }
}
