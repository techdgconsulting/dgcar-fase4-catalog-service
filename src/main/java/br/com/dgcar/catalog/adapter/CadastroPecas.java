package br.com.dgcar.catalog.adapter;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Objects;
import javax.sql.DataSource;

/** Cadastro versionado de peças e dados iniciais de estoque na mesma transação. */
public final class CadastroPecas {
 public record Dados(String nome,String descricao,BigDecimal valorUnitario,Integer quantidadeInicial,Integer estoqueMinimo,Long versaoEsperada,Integer quantidadeEstoque){
  public Dados(String nome,String descricao,BigDecimal valorUnitario,Integer quantidadeInicial,Integer estoqueMinimo,Long versaoEsperada){this(nome,descricao,valorUnitario,quantidadeInicial,estoqueMinimo,versaoEsperada,null);}
 }
 public record Peca(long id,String nome,String descricao,BigDecimal valorUnitario,boolean ativo,long versao,int quantidadeEstoque,int quantidadeReservada,int quantidadeDisponivel,int estoqueMinimo){
  @com.fasterxml.jackson.annotation.JsonProperty("estoqueBaixo") public boolean estoqueBaixo(){return quantidadeEstoque<=estoqueMinimo;}
 }
 private static final java.util.regex.Pattern CONTEUDO_INVALIDO=java.util.regex.Pattern.compile("<!--|-->|<\\?|\\?>|<!\\[CDATA|\\]\\]>|<[^>]+>|\\$\\{|#\\{|\\{\\{|\\}\\}|<%|%>|xsl:|javascript:",java.util.regex.Pattern.CASE_INSENSITIVE);
 private final DataSource db;
 public CadastroPecas(DataSource db){this.db=Objects.requireNonNull(db);}
 public Peca criar(String nome,String descricao,BigDecimal valorUnitario,Integer quantidadeEstoque,Integer estoqueMinimo)throws SQLException{
  int minimo=estoqueMinimo==null?5:estoqueMinimo;
  var dados=new Dados(nome,descricao,valorUnitario,quantidadeEstoque,minimo,0L);
  BigDecimal valor=validar(1,dados);
  for(int tentativa=0;tentativa<1000;tentativa++){
   long id=ProximoIdentificadorCatalogo.obter(db,true);
   try{long versao=salvar(id,dados);return new Peca(id,nome,descricao,valor,true,versao,quantidadeEstoque,0,quantidadeEstoque,minimo);}
   catch(IllegalStateException ex){if(!identificadorOcupado(id))throw ex;}
   catch(SQLException ex){if(!"23505".equals(ex.getSQLState())||!identificadorOcupado(id))throw ex;}
  }
  throw new SQLException("Não foi possível alocar identificador de peça");
 }
 private boolean identificadorOcupado(long id)throws SQLException{
  try(var c=db.getConnection();var q=c.prepareStatement("SELECT EXISTS(SELECT 1 FROM catalog_itens WHERE tipo='PECA' AND referencia_id=?) OR EXISTS(SELECT 1 FROM catalog_pecas WHERE id=?)")){q.setLong(1,id);q.setLong(2,id);try(var r=q.executeQuery()){if(!r.next())throw new SQLException("Consulta de identificador sem resultado");return r.getBoolean(1);}}
 }
 /** Atualização no formato da Fase 3, com bloqueio e preservação das reservas. */
 public Peca atualizar(long id,Dados dados)throws SQLException{
  if(dados==null||dados.versaoEsperada()!=null||dados.quantidadeEstoque()==null)throw new IllegalArgumentException("Dados inválidos");
  var paraValidacao=new Dados(dados.nome(),dados.descricao(),dados.valorUnitario(),dados.quantidadeInicial(),dados.estoqueMinimo()==null?0:dados.estoqueMinimo(),1L,dados.quantidadeEstoque());BigDecimal valor=validar(id,paraValidacao);
  try(var c=db.getConnection()){c.setAutoCommit(false);try{
   long atual;int minimo;try(var q=c.prepareStatement("SELECT i.versao,v.ativo,COALESCE(m.estoque_minimo,5) FROM catalog_itens i JOIN catalog_item_versoes v ON v.tipo=i.tipo AND v.referencia_id=i.referencia_id AND v.versao=i.versao LEFT JOIN catalog_estoque_minimo m ON m.peca_id=i.referencia_id WHERE i.tipo='PECA' AND i.referencia_id=? FOR UPDATE OF i")){q.setLong(1,id);try(var r=q.executeQuery()){if(!r.next()||!r.getBoolean(2)){c.commit();return null;}atual=r.getLong(1);minimo=dados.estoqueMinimo()==null?r.getInt(3):dados.estoqueMinimo();}}
   try(var q=c.prepareStatement("INSERT INTO catalog_pecas(id,quantidade_estoque) VALUES (?,0) ON CONFLICT(id) DO NOTHING")){q.setLong(1,id);q.executeUpdate();}
   int reservado=ajustarEstoque(c,id,dados.quantidadeEstoque());
   long versao=Math.addExact(atual,1);try(var q=c.prepareStatement("UPDATE catalog_itens SET versao=? WHERE tipo='PECA' AND referencia_id=? AND versao=?")){q.setLong(1,versao);q.setLong(2,id);q.setLong(3,atual);if(q.executeUpdate()!=1)throw new SQLException("Versão inconsistente");}
   try(var q=c.prepareStatement("INSERT INTO catalog_item_versoes(tipo,referencia_id,versao,descricao,preco_unitario,ativo) VALUES ('PECA',?,?,?,?,true)")){q.setLong(1,id);q.setLong(2,versao);q.setString(3,dados.nome());q.setBigDecimal(4,valor);q.executeUpdate();}
   try(var q=c.prepareStatement("INSERT INTO catalog_detalhes_pecas(peca_id,descricao) VALUES (?,?) ON CONFLICT(peca_id) DO UPDATE SET descricao=EXCLUDED.descricao")){q.setLong(1,id);q.setString(2,dados.descricao());q.executeUpdate();}
   try(var q=c.prepareStatement("INSERT INTO catalog_estoque_minimo(peca_id,estoque_minimo) VALUES (?,?) ON CONFLICT(peca_id) DO UPDATE SET estoque_minimo=EXCLUDED.estoque_minimo")){q.setLong(1,id);q.setInt(2,minimo);q.executeUpdate();}
   c.commit();return new Peca(id,dados.nome(),dados.descricao(),valor,true,versao,dados.quantidadeEstoque(),reservado,dados.quantidadeEstoque()-reservado,minimo);
  }catch(SQLException|RuntimeException ex){try{c.rollback();}catch(SQLException falha){ex.addSuppressed(falha);}throw ex;}}
 }
 public long salvar(long id,Dados d)throws SQLException{
  BigDecimal valor=validar(id,d);
  boolean novo=d.versaoEsperada()==0;
  try(var c=db.getConnection()){c.setAutoCommit(false);try{
   long versao;
   if(novo){try(var q=c.prepareStatement("INSERT INTO catalog_itens(tipo,referencia_id,versao) VALUES ('PECA',?,1) ON CONFLICT DO NOTHING RETURNING versao")){q.setLong(1,id);try(var r=q.executeQuery()){if(!r.next())throw new IllegalStateException("Versão divergente");versao=r.getLong(1);}}}
   else{try(var q=c.prepareStatement("UPDATE catalog_itens SET versao=versao+1 WHERE tipo='PECA' AND referencia_id=? AND versao=? RETURNING versao")){q.setLong(1,id);q.setLong(2,d.versaoEsperada());try(var r=q.executeQuery()){if(!r.next())throw new IllegalStateException("Versão divergente");versao=r.getLong(1);}}}
   if(!novo)try(var q=c.prepareStatement("SELECT ativo FROM catalog_item_versoes WHERE tipo='PECA' AND referencia_id=? AND versao=?")){q.setLong(1,id);q.setLong(2,versao-1);try(var r=q.executeQuery()){if(!r.next()||!r.getBoolean(1))throw new IllegalStateException("Peça inativa");}}
   try(var q=c.prepareStatement("INSERT INTO catalog_item_versoes(tipo,referencia_id,versao,descricao,preco_unitario,ativo) VALUES ('PECA',?,?,?,?,true)")){q.setLong(1,id);q.setLong(2,versao);q.setString(3,d.nome());q.setBigDecimal(4,valor);q.executeUpdate();}
   try(var q=c.prepareStatement("INSERT INTO catalog_detalhes_pecas(peca_id,descricao) VALUES (?,?) ON CONFLICT(peca_id) DO UPDATE SET descricao=EXCLUDED.descricao")){q.setLong(1,id);q.setString(2,d.descricao());q.executeUpdate();}
   try(var q=c.prepareStatement("INSERT INTO catalog_estoque_minimo(peca_id,estoque_minimo) VALUES (?,?) ON CONFLICT(peca_id) DO UPDATE SET estoque_minimo=EXCLUDED.estoque_minimo")){q.setLong(1,id);q.setInt(2,d.estoqueMinimo());q.executeUpdate();}
   if(novo)try(var q=c.prepareStatement("INSERT INTO catalog_pecas(id,quantidade_estoque) VALUES (?,?)")){q.setLong(1,id);q.setInt(2,d.quantidadeInicial());q.executeUpdate();}
   else try(var q=c.prepareStatement("INSERT INTO catalog_pecas(id,quantidade_estoque) VALUES (?,0) ON CONFLICT(id) DO NOTHING")){q.setLong(1,id);q.executeUpdate();}
   if(!novo&&d.quantidadeEstoque()!=null)ajustarEstoque(c,id,d.quantidadeEstoque());
   c.commit();return versao;
  }catch(SQLException|RuntimeException ex){c.rollback();throw ex;}}
 }
 private static int ajustarEstoque(java.sql.Connection c,long id,int quantidade)throws SQLException{
  int anterior,reservado;
  try(var q=c.prepareStatement("SELECT quantidade_estoque,quantidade_reservada FROM catalog_pecas WHERE id=? FOR UPDATE")){q.setLong(1,id);try(var r=q.executeQuery()){if(!r.next())throw new SQLException("Estoque não encontrado");anterior=r.getInt(1);reservado=r.getInt(2);}}
  if(quantidade<reservado)throw new IllegalStateException("Quantidade inferior às reservas");
  try(var q=c.prepareStatement("UPDATE catalog_pecas SET quantidade_estoque=? WHERE id=?")){q.setInt(1,quantidade);q.setLong(2,id);if(q.executeUpdate()!=1)throw new SQLException("Estoque não encontrado");}
  if(quantidade>anterior)try(var q=c.prepareStatement("INSERT INTO catalog_reposicoes(operacao_id,peca_id,quantidade,estoque_resultante,evento_id) VALUES (?,?,?,?,?)")){q.setObject(1,java.util.UUID.randomUUID());q.setLong(2,id);q.setInt(3,quantidade-anterior);q.setInt(4,quantidade);q.setObject(5,java.util.UUID.randomUUID());q.executeUpdate();}
  return reservado;
 }
 private static BigDecimal validar(long id,Dados d){
  if(id<=0||d==null||d.nome()==null||d.nome().isBlank()||d.nome().length()<2||d.nome().length()>100||d.descricao()!=null&&d.descricao().length()>500||d.valorUnitario()==null||d.versaoEsperada()==null||d.versaoEsperada()<0||d.estoqueMinimo()==null||d.estoqueMinimo()<0||d.estoqueMinimo()>99999)throw new IllegalArgumentException("Dados inválidos");
  if(CONTEUDO_INVALIDO.matcher(d.nome()).find()||d.descricao()!=null&&CONTEUDO_INVALIDO.matcher(d.descricao()).find())throw new IllegalArgumentException("Conteúdo inválido");
  BigDecimal valor=ValorCadastro.normalizar(d.valorUnitario());
  boolean novo=d.versaoEsperada()==0;if(novo&&(d.quantidadeInicial()==null||d.quantidadeInicial()<0||d.quantidadeInicial()>99999||d.quantidadeEstoque()!=null)||!novo&&d.quantidadeInicial()!=null||d.quantidadeEstoque()!=null&&(d.quantidadeEstoque()<0||d.quantidadeEstoque()>99999))throw new IllegalArgumentException("Saldo inválido");
  return valor;
 }
 public Peca consultar(long id)throws SQLException{
  if(id<=0)throw new IllegalArgumentException("Peça inválida");
  try(var c=db.getConnection()){return consultar(c,id);}
 }
 private static Peca consultar(java.sql.Connection c,long id)throws SQLException{
  String sql="SELECT v.descricao,d.descricao,v.preco_unitario,v.ativo,v.versao,COALESCE(p.quantidade_estoque,0),COALESCE(p.quantidade_reservada,0),COALESCE(m.estoque_minimo,5) FROM catalog_itens i JOIN catalog_item_versoes v ON v.tipo=i.tipo AND v.referencia_id=i.referencia_id AND v.versao=i.versao LEFT JOIN catalog_detalhes_pecas d ON d.peca_id=i.referencia_id LEFT JOIN catalog_pecas p ON p.id=i.referencia_id LEFT JOIN catalog_estoque_minimo m ON m.peca_id=i.referencia_id WHERE i.tipo='PECA' AND i.referencia_id=?";
  try(var q=c.prepareStatement(sql)){q.setLong(1,id);try(var r=q.executeQuery()){if(!r.next())return null;int estoque=r.getInt(6),reservado=r.getInt(7);return new Peca(id,r.getString(1),r.getString(2),r.getBigDecimal(3),r.getBoolean(4),r.getLong(5),estoque,reservado,estoque-reservado,r.getInt(8));}}
 }
 public java.util.Optional<ConsultaEstoque.Saldo> disponibilidade(long id)throws SQLException{return new ConsultaEstoque(db).consultar(id);}
 /** Cada chamada gera uma operação nova, como na API anterior. */
 public Peca movimentar(long id,int quantidade,boolean reposicao,java.util.UUID responsavel)throws SQLException{
  if(id<=0||quantidade<=0||responsavel==null)throw new IllegalArgumentException("Dados inválidos");
  try(var c=db.getConnection()){c.setAutoCommit(false);try{
   if(EstadoPeca.bloquear(c,id)!=EstadoPeca.Estado.ATIVA){c.commit();return null;}
   try(var q=c.prepareStatement("INSERT INTO catalog_pecas(id,quantidade_estoque) VALUES (?,0) ON CONFLICT(id) DO NOTHING")){q.setLong(1,id);q.executeUpdate();}
   int resultante;
   String sql=reposicao?"UPDATE catalog_pecas SET quantidade_estoque=quantidade_estoque+? WHERE id=? RETURNING quantidade_estoque":"UPDATE catalog_pecas SET quantidade_estoque=quantidade_estoque-? WHERE id=? AND quantidade_estoque-quantidade_reservada>=? RETURNING quantidade_estoque";
   try(var q=c.prepareStatement(sql)){q.setInt(1,quantidade);q.setLong(2,id);if(!reposicao)q.setInt(3,quantidade);try(var r=q.executeQuery()){if(!r.next())throw new IllegalStateException("Saldo disponível insuficiente");resultante=r.getInt(1);}}
   java.util.UUID operacao=java.util.UUID.randomUUID();
   if(reposicao)try(var q=c.prepareStatement("INSERT INTO catalog_reposicoes(operacao_id,peca_id,quantidade,estoque_resultante,evento_id) VALUES (?,?,?,?,?)")){q.setObject(1,operacao);q.setLong(2,id);q.setInt(3,quantidade);q.setInt(4,resultante);q.setObject(5,java.util.UUID.randomUUID());q.executeUpdate();}
   else try(var q=c.prepareStatement("INSERT INTO catalog_baixas_administrativas(operacao_id,peca_id,quantidade,responsavel_id,motivo,estoque_resultante) VALUES (?,?,?,?,?,?)")){q.setObject(1,operacao);q.setLong(2,id);q.setInt(3,quantidade);q.setObject(4,responsavel);q.setString(5,"Baixa administrativa pela API");q.setInt(6,resultante);q.executeUpdate();}
   Peca resultado=consultar(c,id);if(resultado==null||!resultado.ativo())throw new SQLException("Peça indisponível");c.commit();return resultado;
  }catch(SQLException|RuntimeException ex){try{c.rollback();}catch(SQLException falha){ex.addSuppressed(falha);}throw ex;}}
 }
 public java.util.List<Peca> listar(long apos,int limite)throws SQLException{
  if(apos<0||limite<1||limite>100)throw new IllegalArgumentException("Paginação inválida");
  return listarInterno(apos,limite,false);
 }
 public java.util.List<Peca> listarTodos()throws SQLException{return listarInterno(0,null,false);}
 public java.util.List<Peca> listarEstoqueBaixo()throws SQLException{return listarInterno(0,null,true);}
 private java.util.List<Peca> listarInterno(long apos,Integer limite,boolean apenasBaixo)throws SQLException{
  String sql="SELECT i.referencia_id,v.descricao,d.descricao,v.preco_unitario,v.ativo,v.versao,COALESCE(p.quantidade_estoque,0),COALESCE(p.quantidade_reservada,0),COALESCE(m.estoque_minimo,5) FROM catalog_itens i JOIN catalog_item_versoes v ON v.tipo=i.tipo AND v.referencia_id=i.referencia_id AND v.versao=i.versao LEFT JOIN catalog_detalhes_pecas d ON d.peca_id=i.referencia_id LEFT JOIN catalog_pecas p ON p.id=i.referencia_id LEFT JOIN catalog_estoque_minimo m ON m.peca_id=i.referencia_id WHERE i.tipo='PECA' AND v.ativo=true AND i.referencia_id>?"+(apenasBaixo?" AND COALESCE(p.quantidade_estoque,0)<=COALESCE(m.estoque_minimo,5)":"")+" ORDER BY i.referencia_id"+(limite==null?"":" LIMIT ?");
  try(var c=db.getConnection();var q=c.prepareStatement(sql)){q.setLong(1,apos);if(limite!=null)q.setInt(2,limite);try(var r=q.executeQuery()){var out=new java.util.ArrayList<Peca>();while(r.next()){int total=r.getInt(7),reservado=r.getInt(8);out.add(new Peca(r.getLong(1),r.getString(2),r.getString(3),r.getBigDecimal(4),r.getBoolean(5),r.getLong(6),total,reservado,total-reservado,r.getInt(9)));}return java.util.List.copyOf(out);}}
 }
 public long inativar(long id,long esperada)throws SQLException{
  if(id<=0||esperada<=0)throw new IllegalArgumentException("Dados inválidos");
  try(var c=db.getConnection()){c.setAutoCommit(false);try{
   long versao;try(var q=c.prepareStatement("UPDATE catalog_itens SET versao=versao+1 WHERE tipo='PECA' AND referencia_id=? AND versao=? RETURNING versao")){q.setLong(1,id);q.setLong(2,esperada);try(var r=q.executeQuery()){if(!r.next())throw new IllegalStateException("Versão divergente");versao=r.getLong(1);}}
   try(var q=c.prepareStatement("INSERT INTO catalog_item_versoes(tipo,referencia_id,versao,descricao,preco_unitario,ativo) SELECT tipo,referencia_id,?,descricao,preco_unitario,false FROM catalog_item_versoes WHERE tipo='PECA' AND referencia_id=? AND versao=? AND ativo=true")){q.setLong(1,versao);q.setLong(2,id);q.setLong(3,esperada);if(q.executeUpdate()!=1)throw new IllegalStateException("Peça inativa");}
   c.commit();return versao;
  }catch(SQLException|RuntimeException ex){c.rollback();throw ex;}}
 }
 public boolean excluir(long id)throws SQLException{return ExclusaoCatalogo.excluir(db,"PECA",id);}
}
