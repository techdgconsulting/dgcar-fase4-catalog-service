package br.com.dgcar.catalog.adapter;

import java.sql.SQLException;
import javax.sql.DataSource;

/** Avança a sequência até um identificador ainda não ocupado no catálogo. */
final class ProximoIdentificadorCatalogo {
 private ProximoIdentificadorCatalogo(){}
 static long obter(DataSource db,boolean peca)throws SQLException{
  String sequencia=peca?"catalog_peca_id_seq":"catalog_servico_id_seq";
  String tipo=peca?"PECA":"SERVICO";
  String ocupado="EXISTS (SELECT 1 FROM catalog_itens WHERE tipo='"+tipo+"' AND referencia_id=c.id)"+(peca?" OR EXISTS (SELECT 1 FROM catalog_pecas WHERE id=c.id)":"");
  String sql="WITH RECURSIVE candidatos(id) AS (SELECT nextval('"+sequencia+"') UNION ALL SELECT nextval('"+sequencia+"') FROM candidatos c WHERE "+ocupado+") SELECT c.id FROM candidatos c WHERE NOT ("+ocupado+") LIMIT 1";
  try(var conexao=db.getConnection();var consulta=conexao.prepareStatement(sql);var resultado=consulta.executeQuery()){
   if(!resultado.next())throw new SQLException("Identificador não retornado");return resultado.getLong(1);
  }
 }
}
