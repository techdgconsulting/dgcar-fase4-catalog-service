package br.com.dgcar.catalog.adapter;

import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;

/** Fotografia do estoque físico e das reservas no banco próprio do Catalog. */
public final class ConsultaEstoque {
 public record Saldo(long pecaId,int quantidadeEstoque,int quantidadeReservada,int quantidadeDisponivel) {}
 public record EstoqueBaixo(long pecaId,String descricao,int quantidadeEstoque,int quantidadeReservada,int quantidadeDisponivel,int estoqueMinimo){}
 public record BaixaAdministrativa(int estoqueResultante,boolean repeticao){}
 private final DataSource banco;
 public ConsultaEstoque(DataSource banco){this.banco=Objects.requireNonNull(banco);}
 public CadastroPecas cadastroPecas(){return new CadastroPecas(banco);}
 public CadastroServicos cadastroServicos(){return new CadastroServicos(banco);}
 public ReposicaoEstoque.Resultado repor(long id,java.util.UUID operacao,int quantidade)throws SQLException{return new ReposicaoEstoque(banco).repor(id,operacao,quantidade);}
 public BaixaAdministrativa baixar(long id,java.util.UUID operacao,int quantidade,java.util.UUID responsavel,String motivo)throws SQLException{
  if(id<=0||operacao==null||quantidade<=0||responsavel==null||motivo==null||motivo.isBlank()||!motivo.equals(motivo.trim())||motivo.length()>500)throw new IllegalArgumentException("Baixa inválida");
  try(var c=banco.getConnection()){c.setAutoCommit(false);try{
   try(var q=c.prepareStatement("INSERT INTO catalog_baixas_administrativas(operacao_id,peca_id,quantidade,responsavel_id,motivo) VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING")){q.setObject(1,operacao);q.setLong(2,id);q.setInt(3,quantidade);q.setObject(4,responsavel);q.setString(5,motivo);q.executeUpdate();}
   try(var q=c.prepareStatement("SELECT peca_id,quantidade,responsavel_id,motivo,estoque_resultante FROM catalog_baixas_administrativas WHERE operacao_id=? FOR UPDATE")){q.setObject(1,operacao);try(var r=q.executeQuery()){
    if(!r.next())throw new SQLException("Operação não encontrada");if(r.getLong(1)!=id||r.getInt(2)!=quantidade||!responsavel.equals(r.getObject(3,java.util.UUID.class))||!motivo.equals(r.getString(4)))throw new IllegalStateException("Operação divergente");
    Integer resultado=(Integer)r.getObject(5);if(resultado!=null){c.commit();return new BaixaAdministrativa(resultado,true);}
   }}
   if(EstadoPeca.bloquear(c,id)==EstadoPeca.Estado.INATIVA)throw new java.util.NoSuchElementException("Peça não cadastrada");
   int restante;try(var q=c.prepareStatement("UPDATE catalog_pecas SET quantidade_estoque=quantidade_estoque-? WHERE id=? AND quantidade_estoque-quantidade_reservada>=? RETURNING quantidade_estoque")){q.setInt(1,quantidade);q.setLong(2,id);q.setInt(3,quantidade);try(var r=q.executeQuery()){if(!r.next())throw new IllegalStateException("Saldo disponível insuficiente ou peça sem estoque");restante=r.getInt(1);}}
   try(var q=c.prepareStatement("UPDATE catalog_baixas_administrativas SET estoque_resultante=? WHERE operacao_id=?")){q.setInt(1,restante);q.setObject(2,operacao);q.executeUpdate();}c.commit();return new BaixaAdministrativa(restante,false);
  }catch(SQLException|RuntimeException ex){c.rollback();throw ex;}}
 }
 public boolean definirMinimo(long id,int minimo)throws SQLException{
  if(id<=0||minimo<0||minimo>99999)throw new IllegalArgumentException("Estoque mínimo inválido");
  try(var c=banco.getConnection()){c.setAutoCommit(false);try{
   if(EstadoPeca.bloquear(c,id)!=EstadoPeca.Estado.ATIVA){c.commit();return false;}
   try(var q=c.prepareStatement("SELECT 1 FROM catalog_detalhes_pecas WHERE peca_id=?")){q.setLong(1,id);try(var r=q.executeQuery()){if(r.next())throw new IllegalStateException("Peça gerenciada pelo cadastro administrativo");}}
   try(var q=c.prepareStatement("INSERT INTO catalog_estoque_minimo(peca_id,estoque_minimo) VALUES (?,?) ON CONFLICT(peca_id) DO UPDATE SET estoque_minimo=EXCLUDED.estoque_minimo")){q.setLong(1,id);q.setInt(2,minimo);q.executeUpdate();}c.commit();return true;
  }catch(SQLException|RuntimeException ex){c.rollback();throw ex;}}
 }
 public java.util.List<EstoqueBaixo> listarBaixo(long apos,int limite)throws SQLException{
  if(apos<0||limite<1||limite>100)throw new IllegalArgumentException("Paginação inválida");
  String sql="""
   SELECT i.referencia_id,v.descricao,COALESCE(p.quantidade_estoque,0),COALESCE(p.quantidade_reservada,0),COALESCE(m.estoque_minimo,5)
   FROM catalog_itens i JOIN catalog_item_versoes v ON v.tipo=i.tipo AND v.referencia_id=i.referencia_id AND v.versao=i.versao
   LEFT JOIN catalog_pecas p ON p.id=i.referencia_id LEFT JOIN catalog_estoque_minimo m ON m.peca_id=i.referencia_id
   WHERE i.tipo='PECA' AND v.ativo=true AND i.referencia_id>? AND COALESCE(p.quantidade_estoque,0)<=COALESCE(m.estoque_minimo,5)
   ORDER BY i.referencia_id LIMIT ?
   """;
  try(var c=banco.getConnection();var q=c.prepareStatement(sql)){q.setLong(1,apos);q.setInt(2,limite);try(var r=q.executeQuery()){var out=new java.util.ArrayList<EstoqueBaixo>();while(r.next()){int total=r.getInt(3),reservado=r.getInt(4);out.add(new EstoqueBaixo(r.getLong(1),r.getString(2),total,reservado,total-reservado,r.getInt(5)));}return java.util.List.copyOf(out);}}
 }
 public Optional<Saldo> consultar(long id)throws SQLException{
  if(id<=0)throw new IllegalArgumentException("Peça inválida");
  try(var c=banco.getConnection();var q=c.prepareStatement("SELECT quantidade_estoque,quantidade_reservada FROM catalog_pecas p WHERE id=? AND NOT EXISTS (SELECT 1 FROM catalog_itens i JOIN catalog_item_versoes v ON v.tipo=i.tipo AND v.referencia_id=i.referencia_id AND v.versao=i.versao WHERE i.tipo='PECA' AND i.referencia_id=p.id AND v.ativo=false)")){
   q.setLong(1,id);try(var r=q.executeQuery()){if(!r.next())return Optional.empty();int estoque=r.getInt(1),reservado=r.getInt(2);return Optional.of(new Saldo(id,estoque,reservado,estoque-reservado));}
  }
 }
}
