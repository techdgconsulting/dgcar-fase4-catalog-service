package br.com.dgcar.catalog.adapter;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ValorCadastroTest {
 @Test void validaLimitesAntesDeArredondar(){
  assertEquals(new BigDecimal("10.13"),ValorCadastro.normalizar(new BigDecimal("10.125")));
  assertEquals(new BigDecimal("10.12"),ValorCadastro.normalizar(new BigDecimal("10.124")));
  assertEquals(new BigDecimal("0.01"),ValorCadastro.normalizar(new BigDecimal("0.01")));
  assertEquals(new BigDecimal("999999.99"),ValorCadastro.normalizar(new BigDecimal("999999.99")));
  assertThrows(IllegalArgumentException.class,()->ValorCadastro.normalizar(new BigDecimal("0.009")));
  assertThrows(IllegalArgumentException.class,()->ValorCadastro.normalizar(new BigDecimal("999999.991")));
 }
}
