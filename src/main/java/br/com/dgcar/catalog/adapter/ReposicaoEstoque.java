package br.com.dgcar.catalog.adapter;

import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;

/** Reposição idempotente com registro e saldo na mesma transação. */
public final class ReposicaoEstoque {
 public record Resultado(int estoqueResultante,boolean repeticao) {}
 private final DataSource banco;
 public ReposicaoEstoque(DataSource banco){this.banco=Objects.requireNonNull(banco);}
 public Resultado repor(long pecaId,UUID operacaoId,int quantidade)throws SQLException{
  if(pecaId<=0||operacaoId==null||quantidade<=0)throw new IllegalArgumentException("Reposição inválida");
  try(var c=banco.getConnection()){
   c.setAutoCommit(false);
   try{
    try(var p=c.prepareStatement("INSERT INTO catalog_reposicoes(operacao_id,peca_id,quantidade) VALUES (?,?,?) ON CONFLICT DO NOTHING")){p.setObject(1,operacaoId);p.setLong(2,pecaId);p.setInt(3,quantidade);p.executeUpdate();}
    try(var p=c.prepareStatement("SELECT peca_id,quantidade,estoque_resultante FROM catalog_reposicoes WHERE operacao_id=? FOR UPDATE")){
     p.setObject(1,operacaoId);try(var r=p.executeQuery()){
      if(!r.next())throw new SQLException("Operação não encontrada");
      if(r.getLong(1)!=pecaId||r.getInt(2)!=quantidade)throw new IllegalStateException("Operação divergente");
      Integer anterior=(Integer)r.getObject(3);if(anterior!=null){c.commit();return new Resultado(anterior,true);}
     }
    }
    if(EstadoPeca.bloquear(c,pecaId)!=EstadoPeca.Estado.ATIVA)throw new java.util.NoSuchElementException("Peça não cadastrada");
    int estoque;
    try(var p=c.prepareStatement("INSERT INTO catalog_pecas(id,quantidade_estoque) VALUES (?,?) ON CONFLICT(id) DO UPDATE SET quantidade_estoque=catalog_pecas.quantidade_estoque+EXCLUDED.quantidade_estoque RETURNING quantidade_estoque")){
     p.setLong(1,pecaId);p.setInt(2,quantidade);try(var r=p.executeQuery()){r.next();estoque=r.getInt(1);}
    }
    try(var p=c.prepareStatement("UPDATE catalog_reposicoes SET estoque_resultante=?,evento_id=? WHERE operacao_id=?")){p.setInt(1,estoque);p.setObject(2,UUID.randomUUID());p.setObject(3,operacaoId);p.executeUpdate();}
    c.commit();return new Resultado(estoque,false);
   }catch(SQLException|RuntimeException ex){c.rollback();throw ex;}
  }
 }
}
