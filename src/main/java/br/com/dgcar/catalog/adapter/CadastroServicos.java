package br.com.dgcar.catalog.adapter;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Objects;
import javax.sql.DataSource;

public final class CadastroServicos {
 public record Dados(String nome,String descricao,BigDecimal valorUnitario,Integer tempoEstimadoMinutos,Long versaoEsperada){}
 public record Servico(long id,String nome,String descricao,BigDecimal valorUnitario,Integer tempoEstimadoMinutos,boolean ativo,long versao){}
 private static final java.util.regex.Pattern INVALIDO=java.util.regex.Pattern.compile("<!--|-->|<\\?|\\?>|<!\\[CDATA|\\]\\]>|<[^>]+>|\\$\\{|#\\{|\\{\\{|\\}\\}|<%|%>|xsl:|javascript:",java.util.regex.Pattern.CASE_INSENSITIVE);
 private final DataSource db;
 public CadastroServicos(DataSource db){this.db=Objects.requireNonNull(db);}
 public Servico criar(String nome,String descricao,BigDecimal valorUnitario,Integer tempoEstimadoMinutos)throws SQLException{
  var dados=new Dados(nome,descricao,valorUnitario,tempoEstimadoMinutos,0L);BigDecimal preco=validar(1,dados);
  for(int tentativa=0;tentativa<1000;tentativa++){
   long id=ProximoIdentificadorCatalogo.obter(db,false);
   try{long versao=salvar(id,dados);return new Servico(id,nome,descricao,preco,tempoEstimadoMinutos,true,versao);}
   catch(IllegalStateException ex){if(!identificadorOcupado(id))throw ex;}
   catch(SQLException ex){if(!"23505".equals(ex.getSQLState())||!identificadorOcupado(id))throw ex;}
  }
  throw new SQLException("Não foi possível alocar identificador de serviço");
 }
 private boolean identificadorOcupado(long id)throws SQLException{try(var c=db.getConnection();var q=c.prepareStatement("SELECT EXISTS(SELECT 1 FROM catalog_itens WHERE tipo='SERVICO' AND referencia_id=?)")){q.setLong(1,id);try(var r=q.executeQuery()){if(!r.next())throw new SQLException("Consulta de identificador sem resultado");return r.getBoolean(1);}}}
 /** Atualização sem versão informada, serializada com outras alterações do mesmo serviço. */
 public Servico atualizar(long id,Dados dados)throws SQLException{
  if(dados==null||dados.versaoEsperada()!=null)throw new IllegalArgumentException("Dados inválidos");
  var validacao=new Dados(dados.nome(),dados.descricao(),dados.valorUnitario(),dados.tempoEstimadoMinutos(),1L);BigDecimal preco=validar(id,validacao);
  try(var c=db.getConnection()){c.setAutoCommit(false);try{
   long atual;try(var q=c.prepareStatement("SELECT i.versao,v.ativo FROM catalog_itens i JOIN catalog_item_versoes v ON v.tipo=i.tipo AND v.referencia_id=i.referencia_id AND v.versao=i.versao WHERE i.tipo='SERVICO' AND i.referencia_id=? FOR UPDATE OF i")){q.setLong(1,id);try(var r=q.executeQuery()){if(!r.next()||!r.getBoolean(2)){c.commit();return null;}atual=r.getLong(1);}}
   long versao=Math.addExact(atual,1);
   try(var q=c.prepareStatement("UPDATE catalog_itens SET versao=? WHERE tipo='SERVICO' AND referencia_id=? AND versao=?")){q.setLong(1,versao);q.setLong(2,id);q.setLong(3,atual);if(q.executeUpdate()!=1)throw new SQLException("Versão inconsistente");}
   try(var q=c.prepareStatement("INSERT INTO catalog_item_versoes(tipo,referencia_id,versao,descricao,preco_unitario,ativo) VALUES ('SERVICO',?,?,?,?,true)")){q.setLong(1,id);q.setLong(2,versao);q.setString(3,dados.nome());q.setBigDecimal(4,preco);q.executeUpdate();}
   try(var q=c.prepareStatement("INSERT INTO catalog_detalhes_servicos(servico_id,descricao,tempo_estimado_minutos) VALUES (?,?,?) ON CONFLICT(servico_id) DO UPDATE SET descricao=EXCLUDED.descricao,tempo_estimado_minutos=EXCLUDED.tempo_estimado_minutos")){q.setLong(1,id);q.setString(2,dados.descricao());q.setObject(3,dados.tempoEstimadoMinutos(),java.sql.Types.INTEGER);q.executeUpdate();}
   c.commit();return new Servico(id,dados.nome(),dados.descricao(),preco,dados.tempoEstimadoMinutos(),true,versao);
  }catch(SQLException|RuntimeException ex){try{c.rollback();}catch(SQLException falha){ex.addSuppressed(falha);}throw ex;}}
 }
 public long salvar(long id,Dados d)throws SQLException{
  BigDecimal preco=validar(id,d);
  try(var c=db.getConnection()){c.setAutoCommit(false);try{long versao;
   if(d.versaoEsperada()==0){try(var q=c.prepareStatement("INSERT INTO catalog_itens(tipo,referencia_id,versao) VALUES ('SERVICO',?,1) ON CONFLICT DO NOTHING RETURNING versao")){q.setLong(1,id);try(var r=q.executeQuery()){if(!r.next())throw new IllegalStateException("Versão divergente");versao=r.getLong(1);}}}
   else{try(var q=c.prepareStatement("UPDATE catalog_itens SET versao=versao+1 WHERE tipo='SERVICO' AND referencia_id=? AND versao=? RETURNING versao")){q.setLong(1,id);q.setLong(2,d.versaoEsperada());try(var r=q.executeQuery()){if(!r.next())throw new IllegalStateException("Versão divergente");versao=r.getLong(1);}}
    try(var q=c.prepareStatement("SELECT ativo FROM catalog_item_versoes WHERE tipo='SERVICO' AND referencia_id=? AND versao=?")){q.setLong(1,id);q.setLong(2,versao-1);try(var r=q.executeQuery()){if(!r.next()||!r.getBoolean(1))throw new IllegalStateException("Serviço inativo");}}}
   try(var q=c.prepareStatement("INSERT INTO catalog_item_versoes(tipo,referencia_id,versao,descricao,preco_unitario,ativo) VALUES ('SERVICO',?,?,?,?,true)")){q.setLong(1,id);q.setLong(2,versao);q.setString(3,d.nome());q.setBigDecimal(4,preco);q.executeUpdate();}
   try(var q=c.prepareStatement("INSERT INTO catalog_detalhes_servicos(servico_id,descricao,tempo_estimado_minutos) VALUES (?,?,?) ON CONFLICT(servico_id) DO UPDATE SET descricao=EXCLUDED.descricao,tempo_estimado_minutos=EXCLUDED.tempo_estimado_minutos")){q.setLong(1,id);q.setString(2,d.descricao());q.setObject(3,d.tempoEstimadoMinutos(),java.sql.Types.INTEGER);q.executeUpdate();}c.commit();return versao;
  }catch(SQLException|RuntimeException ex){c.rollback();throw ex;}}
 }
 private static BigDecimal validar(long id,Dados d){
  if(id<=0||d==null||d.nome()==null||d.nome().isBlank()||d.nome().length()<2||d.nome().length()>100||d.descricao()!=null&&d.descricao().length()>500||d.valorUnitario()==null||d.versaoEsperada()==null||d.versaoEsperada()<0||d.tempoEstimadoMinutos()!=null&&(d.tempoEstimadoMinutos()<1||d.tempoEstimadoMinutos()>14400))throw new IllegalArgumentException("Dados inválidos");
  if(INVALIDO.matcher(d.nome()).find()||d.descricao()!=null&&INVALIDO.matcher(d.descricao()).find())throw new IllegalArgumentException("Conteúdo inválido");
  BigDecimal preco=ValorCadastro.normalizar(d.valorUnitario());
  return preco;
 }
 public long inativar(long id,long esperada)throws SQLException{
  if(id<=0||esperada<=0)throw new IllegalArgumentException("Dados inválidos");try(var c=db.getConnection()){c.setAutoCommit(false);try{long versao;
   try(var q=c.prepareStatement("UPDATE catalog_itens SET versao=versao+1 WHERE tipo='SERVICO' AND referencia_id=? AND versao=? RETURNING versao")){q.setLong(1,id);q.setLong(2,esperada);try(var r=q.executeQuery()){if(!r.next())throw new IllegalStateException("Versão divergente");versao=r.getLong(1);}}
   try(var q=c.prepareStatement("INSERT INTO catalog_item_versoes(tipo,referencia_id,versao,descricao,preco_unitario,ativo) SELECT tipo,referencia_id,?,descricao,preco_unitario,false FROM catalog_item_versoes WHERE tipo='SERVICO' AND referencia_id=? AND versao=? AND ativo=true")){q.setLong(1,versao);q.setLong(2,id);q.setLong(3,esperada);if(q.executeUpdate()!=1)throw new IllegalStateException("Serviço inativo");}c.commit();return versao;
  }catch(SQLException|RuntimeException ex){c.rollback();throw ex;}}
 }
 public boolean excluir(long id)throws SQLException{return ExclusaoCatalogo.excluir(db,"SERVICO",id);}
 public Servico consultar(long id)throws SQLException{if(id<=0)throw new IllegalArgumentException("ID inválido");try(var c=db.getConnection();var q=c.prepareStatement("SELECT v.descricao,d.descricao,v.preco_unitario,d.tempo_estimado_minutos,v.ativo,v.versao FROM catalog_itens i JOIN catalog_item_versoes v ON v.tipo=i.tipo AND v.referencia_id=i.referencia_id AND v.versao=i.versao LEFT JOIN catalog_detalhes_servicos d ON d.servico_id=i.referencia_id WHERE i.tipo='SERVICO' AND i.referencia_id=?")){q.setLong(1,id);try(var r=q.executeQuery()){return r.next()?new Servico(id,r.getString(1),r.getString(2),r.getBigDecimal(3),(Integer)r.getObject(4),r.getBoolean(5),r.getLong(6)):null;}}}
 public java.util.List<Servico> listar(long apos,int limite)throws SQLException{if(apos<0||limite<1||limite>100)throw new IllegalArgumentException("Paginação inválida");return listarInterno(apos,limite);}
 public java.util.List<Servico> listarTodos()throws SQLException{return listarInterno(0,null);}
 private java.util.List<Servico> listarInterno(long apos,Integer limite)throws SQLException{
  String sql="SELECT i.referencia_id,v.descricao,d.descricao,v.preco_unitario,d.tempo_estimado_minutos,v.ativo,v.versao FROM catalog_itens i JOIN catalog_item_versoes v ON v.tipo=i.tipo AND v.referencia_id=i.referencia_id AND v.versao=i.versao LEFT JOIN catalog_detalhes_servicos d ON d.servico_id=i.referencia_id WHERE i.tipo='SERVICO' AND v.ativo=true AND i.referencia_id>? ORDER BY i.referencia_id"+(limite==null?"":" LIMIT ?");
  try(var c=db.getConnection();var q=c.prepareStatement(sql)){q.setLong(1,apos);if(limite!=null)q.setInt(2,limite);try(var r=q.executeQuery()){var out=new java.util.ArrayList<Servico>();while(r.next())out.add(new Servico(r.getLong(1),r.getString(2),r.getString(3),r.getBigDecimal(4),(Integer)r.getObject(5),r.getBoolean(6),r.getLong(7)));return java.util.List.copyOf(out);}}
 }
}
