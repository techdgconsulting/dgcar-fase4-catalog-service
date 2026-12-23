package br.com.dgcar.catalog.adapter;

import java.sql.SQLException;
import javax.sql.DataSource;

/** Remove o item do catálogo ativo e preserva suas versões históricas. */
final class ExclusaoCatalogo {
 private ExclusaoCatalogo(){}
 static boolean excluir(DataSource db,String tipo,long id)throws SQLException{
  if(id<=0||!("PECA".equals(tipo)||"SERVICO".equals(tipo)))throw new IllegalArgumentException("Item inválido");
  try(var c=db.getConnection()){c.setAutoCommit(false);try{
   long atual;
   try(var q=c.prepareStatement("SELECT i.versao,v.ativo FROM catalog_itens i JOIN catalog_item_versoes v ON v.tipo=i.tipo AND v.referencia_id=i.referencia_id AND v.versao=i.versao WHERE i.tipo=? AND i.referencia_id=? FOR UPDATE OF i")){q.setString(1,tipo);q.setLong(2,id);try(var r=q.executeQuery()){if(!r.next()||!r.getBoolean(2)){c.commit();return false;}atual=r.getLong(1);}}
   long proxima=Math.addExact(atual,1);
   try(var q=c.prepareStatement("UPDATE catalog_itens SET versao=? WHERE tipo=? AND referencia_id=? AND versao=?")){q.setLong(1,proxima);q.setString(2,tipo);q.setLong(3,id);q.setLong(4,atual);if(q.executeUpdate()!=1)throw new SQLException("Versão inconsistente");}
   try(var q=c.prepareStatement("INSERT INTO catalog_item_versoes(tipo,referencia_id,versao,descricao,preco_unitario,ativo) SELECT tipo,referencia_id,?,descricao,preco_unitario,false FROM catalog_item_versoes WHERE tipo=? AND referencia_id=? AND versao=? AND ativo=true")){q.setLong(1,proxima);q.setString(2,tipo);q.setLong(3,id);q.setLong(4,atual);if(q.executeUpdate()!=1)throw new SQLException("Versão inconsistente");}
   c.commit();return true;
  }catch(SQLException|RuntimeException ex){try{c.rollback();}catch(SQLException falha){ex.addSuppressed(falha);}throw ex;}}
 }
}
