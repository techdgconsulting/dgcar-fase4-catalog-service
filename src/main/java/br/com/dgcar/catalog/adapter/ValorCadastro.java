package br.com.dgcar.catalog.adapter;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Aplica os limites de entrada e a escala monetária do cadastro. */
final class ValorCadastro {
 private ValorCadastro(){}
 static BigDecimal normalizar(BigDecimal valor){
  if(valor==null||valor.compareTo(new BigDecimal("0.01"))<0||valor.compareTo(new BigDecimal("999999.99"))>0)throw new IllegalArgumentException("Preço inválido");
  return valor.setScale(2,RoundingMode.HALF_UP);
 }
}
