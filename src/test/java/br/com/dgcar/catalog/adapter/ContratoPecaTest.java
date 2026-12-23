package br.com.dgcar.catalog.adapter;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ContratoPecaTest {
 @Test void indicadorConsideraEstoqueFisicoEMinimo(){
  var json=new ObjectMapper();
  var abaixo=new CadastroPecas.Peca(1,"Peça",null,new BigDecimal("10.00"),true,1,4,1,3,5);
  var limite=new CadastroPecas.Peca(2,"Peça",null,new BigDecimal("10.00"),true,1,5,4,1,5);
  var acima=new CadastroPecas.Peca(3,"Peça",null,new BigDecimal("10.00"),true,1,6,5,1,5);
  assertTrue(json.valueToTree(abaixo).path("estoqueBaixo").asBoolean());
  assertTrue(json.valueToTree(limite).path("estoqueBaixo").asBoolean());
  assertFalse(json.valueToTree(acima).path("estoqueBaixo").asBoolean());
 }
}
