package br.com.dgcar.catalog.adapter;

import java.sql.Connection;
import java.sql.SQLException;

/** Bloqueia o cadastro antes de alterar estoque, em ordem compatível com a exclusão. */
final class EstadoPeca {
 enum Estado { AUSENTE, ATIVA, INATIVA }
 private EstadoPeca(){}
 static Estado bloquear(Connection c,long id)throws SQLException{
  try(var q=c.prepareStatement("SELECT v.ativo FROM catalog_itens i JOIN catalog_item_versoes v ON v.tipo=i.tipo AND v.referencia_id=i.referencia_id AND v.versao=i.versao WHERE i.tipo='PECA' AND i.referencia_id=? FOR UPDATE OF i")){
   q.setLong(1,id);try(var r=q.executeQuery()){return !r.next()?Estado.AUSENTE:r.getBoolean(1)?Estado.ATIVA:Estado.INATIVA;}
  }
 }
}
