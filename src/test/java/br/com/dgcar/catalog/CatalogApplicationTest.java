package br.com.dgcar.catalog;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CatalogApplicationTest {
    @Test void configuracoesSaoObrigatoriasEIntervalosDevemSerPositivos() {
        assertThrows(IllegalArgumentException.class, () -> CatalogApplication.obrigatoria(Map.of(), "A"));
        assertThrows(IllegalArgumentException.class, () -> CatalogApplication.obrigatoria(Map.of("A", "  "), "A"));
        assertEquals("valor", CatalogApplication.obrigatoria(Map.of("A", "valor"), "A"));
        assertEquals(100, CatalogApplication.numero(Map.of(), "A", 100));
        assertEquals(5, CatalogApplication.numero(Map.of("A", "5"), "A", 100));
        assertThrows(IllegalArgumentException.class, () -> CatalogApplication.numero(Map.of("A", "0"), "A", 100));
    }
}
