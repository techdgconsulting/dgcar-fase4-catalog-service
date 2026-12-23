package br.com.dgcar.catalog.adapter;

import br.com.dgcar.catalog.security.AutorizadorLocal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.*;
import java.net.URI;
import java.net.http.*;
import java.security.KeyPairGenerator;
import java.security.interfaces.*;
import java.time.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.*;

/** Schema isolado em PostgreSQL temporário do Testcontainers. */
@Testcontainers
class EstoqueMinimoAmbienteExistenteTest {
 @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
 @Test void configuraEListaEstoqueBaixo()throws Exception{
  String schema="teste_"+UUID.randomUUID().toString().replace("-","");
  var admin=new PGSimpleDataSource();admin.setURL(postgres.getJdbcUrl());admin.setUser(postgres.getUsername());admin.setPassword(postgres.getPassword());
  try(var c=admin.getConnection();var q=c.createStatement()){q.execute("CREATE SCHEMA "+schema);}
  try{
   var db=new PGSimpleDataSource();db.setURL(postgres.getJdbcUrl());db.setCurrentSchema(schema);db.setUser(postgres.getUsername());db.setPassword(postgres.getPassword());
   Flyway.configure().dataSource(db).schemas(schema).defaultSchema(schema).target("10").load().migrate();
   try(var c=db.getConnection();var q=c.createStatement()){
    q.execute("INSERT INTO catalog_itens(tipo,referencia_id,versao) VALUES ('PECA',1,1),('PECA',2,1)");
    q.execute("INSERT INTO catalog_item_versoes(tipo,referencia_id,versao,descricao,preco_unitario,ativo) VALUES ('PECA',1,1,'Peça teste',10,true),('PECA',2,1,'Peça sem saldo',20,true)");
    q.execute("INSERT INTO catalog_pecas(id,quantidade_estoque,quantidade_reservada) VALUES (1,6,2)");
   }
   Flyway.configure().dataSource(db).schemas(schema).defaultSchema(schema).load().migrate();
   var precos=new PostgresPrecosRepository(db);
   try(var c=db.getConnection();var q=c.createStatement();var r=q.executeQuery("SELECT quantidade_estoque,quantidade_reservada FROM catalog_pecas WHERE id=1")){assertTrue(r.next());assertEquals(6,r.getInt(1));assertEquals(2,r.getInt(2));}
   var g=KeyPairGenerator.getInstance("RSA");g.initialize(2048);var keys=g.generateKeyPair();var auth=new AutorizadorLocal((RSAPublicKey)keys.getPublic(),"iss","aud","kid",Clock.systemUTC());
   String gestor=token(keys,"GESTOR"),atendente=token(keys,"ATENDENTE");
   try(var api=ApiLocalCatalog.iniciar(new ConsultaReservaOperacional(db),precos,new ConsultaEstoque(db),0,auth)){
    var http=HttpClient.newHttpClient();String base="http://127.0.0.1:"+api.porta()+"/v1/estoque/";
    assertEquals(401,get(http,base+"baixo",null).statusCode());assertEquals(403,get(http,base+"baixo",atendente).statusCode());
    var inicial=new ObjectMapper().readTree(get(http,base+"baixo",gestor).body());assertEquals(1,inicial.size());assertEquals(2,inicial.get(0).path("pecaId").asInt());
    String baixoCompleto="http://127.0.0.1:"+api.porta()+"/v1/pecas/estoque-baixo";assertEquals(403,get(http,baixoCompleto,atendente).statusCode());
    var baixoFase3=new ObjectMapper().readTree(get(http,baixoCompleto,gestor).body());assertEquals(1,baixoFase3.size());assertEquals(2,baixoFase3.get(0).path("id").asInt());assertEquals("Peça sem saldo",baixoFase3.get(0).path("nome").asText());assertTrue(baixoFase3.get(0).path("estoqueBaixo").asBoolean());assertEquals(20,baixoFase3.get(0).path("valorUnitario").asInt());
    assertEquals(403,put(http,base+"1/minimo",atendente,"{\"estoqueMinimo\":6}").statusCode());
    assertEquals(400,put(http,base+"1/minimo",gestor,"{\"estoqueMinimo\":-1}").statusCode());assertEquals(404,put(http,base+"999/minimo",gestor,"{\"estoqueMinimo\":6}").statusCode());
    assertEquals(400,put(http,base+"1/minimo",gestor,"{\"estoqueMinimo\":100000}").statusCode());
    assertEquals(200,put(http,base+"1/minimo",gestor,"{\"estoqueMinimo\":6}").statusCode());
    var baixo=new ObjectMapper().readTree(get(http,base+"baixo?aposId=0&limite=10",gestor).body());assertEquals(2,baixo.size());assertEquals(6,baixo.get(0).path("estoqueMinimo").asInt());assertEquals(4,baixo.get(0).path("quantidadeDisponivel").asInt());
    assertEquals(1,new ObjectMapper().readTree(get(http,base+"baixo?aposId=1&limite=1",gestor).body()).size());assertEquals(400,get(http,base+"baixo?limite=0",gestor).statusCode());
    String op=UUID.randomUUID().toString(),body="{\"operacaoId\":\""+op+"\",\"quantidade\":2,\"motivo\":\"Ajuste de teste\"}";
    assertEquals(403,post(http,base+"1/baixas",atendente,body).statusCode());
    var primeira=post(http,base+"1/baixas",gestor,body);assertEquals(200,primeira.statusCode());assertFalse(new ObjectMapper().readTree(primeira.body()).path("repeticao").asBoolean());
    var repetida=post(http,base+"1/baixas",gestor,body);assertEquals(200,repetida.statusCode());assertTrue(new ObjectMapper().readTree(repetida.body()).path("repeticao").asBoolean());
    assertEquals(409,post(http,base+"1/baixas",gestor,body.replace("\"quantidade\":2","\"quantidade\":1")).statusCode());
    assertEquals(409,post(http,base+"1/baixas",gestor,"{\"operacaoId\":\""+UUID.randomUUID()+"\",\"quantidade\":3,\"motivo\":\"Teste\"}").statusCode());
    try(var c=db.getConnection();var q=c.createStatement();var r=q.executeQuery("SELECT quantidade_estoque,quantidade_reservada FROM catalog_pecas WHERE id=1")){assertTrue(r.next());assertEquals(4,r.getInt(1));assertEquals(2,r.getInt(2));}
    var pool=java.util.concurrent.Executors.newFixedThreadPool(2);var inicio=new java.util.concurrent.CountDownLatch(1);
    try{java.util.concurrent.Callable<Integer> concorrente=()->{String pedido="{\"operacaoId\":\""+UUID.randomUUID()+"\",\"quantidade\":2,\"motivo\":\"Concorrência de teste\"}";inicio.await();return post(http,base+"1/baixas",gestor,pedido).statusCode();};
     var a=pool.submit(concorrente);var b=pool.submit(concorrente);inicio.countDown();var resultados=new java.util.ArrayList<>(java.util.List.of(a.get(),b.get()));java.util.Collections.sort(resultados);assertEquals(java.util.List.of(200,409),resultados);
    }finally{pool.shutdownNow();}
    try(var c=db.getConnection();var q=c.createStatement();var r=q.executeQuery("SELECT quantidade_estoque,quantidade_reservada FROM catalog_pecas WHERE id=1")){assertTrue(r.next());assertEquals(2,r.getInt(1));assertEquals(2,r.getInt(2));}
    String pecas="http://127.0.0.1:"+api.porta()+"/v1/pecas/3";
    String criar="{\"nome\":\"Filtro\",\"descricao\":\"Óleo\",\"valorUnitario\":25.50,\"quantidadeInicial\":4,\"estoqueMinimo\":2,\"versaoEsperada\":0}";
    assertEquals(403,put(http,pecas,atendente,criar).statusCode());assertEquals(200,put(http,pecas,gestor,criar).statusCode());assertEquals(409,put(http,pecas,gestor,criar).statusCode());
    assertEquals(409,put(http,base+"3/minimo",gestor,"{\"estoqueMinimo\":9}").statusCode());
    var peca=new ObjectMapper().readTree(get(http,pecas,gestor).body());assertEquals("Filtro",peca.path("nome").asText());assertEquals(4,peca.path("quantidadeEstoque").asInt());assertEquals(1,peca.path("versao").asInt());
    String atualizar="{\"nome\":\"Filtro novo\",\"descricao\":\"Revisado\",\"valorUnitario\":30.00,\"estoqueMinimo\":3,\"versaoEsperada\":1}";
    assertEquals(200,put(http,pecas,gestor,atualizar).statusCode());assertEquals(409,put(http,pecas,gestor,atualizar).statusCode());
    peca=new ObjectMapper().readTree(get(http,pecas,gestor).body());assertEquals("Filtro novo",peca.path("nome").asText());assertEquals(4,peca.path("quantidadeEstoque").asInt());assertEquals(2,peca.path("versao").asInt());
    assertEquals(400,put(http,pecas,gestor,atualizar.replace("Filtro novo","<script>x</script>").replace("\"versaoEsperada\":1","\"versaoEsperada\":2")).statusCode());
    assertEquals(403,delete(http,pecas+"?versaoEsperada=2",atendente).statusCode());assertEquals(200,delete(http,pecas+"?versaoEsperada=2",gestor).statusCode());assertEquals(409,delete(http,pecas+"?versaoEsperada=2",gestor).statusCode());
    assertEquals(404,get(http,pecas,gestor).statusCode());var pecaHistorica=new CadastroPecas(db).consultar(3);assertFalse(pecaHistorica.ativo());assertEquals(3,pecaHistorica.versao());assertEquals(4,pecaHistorica.quantidadeEstoque());
    assertEquals(404,put(http,base+"3/minimo",gestor,"{\"estoqueMinimo\":9}").statusCode());assertEquals(3,pecaHistorica.estoqueMinimo());
    assertEquals(409,put(http,pecas,gestor,atualizar.replace("\"versaoEsperada\":1","\"versaoEsperada\":3")).statusCode());
    String precoAntigo="http://127.0.0.1:"+api.porta()+"/v1/itens/PECA/3";
    String reativar="{\"descricao\":\"Tentativa\",\"preco\":30.00,\"ativo\":true,\"versaoEsperada\":3}";
    assertEquals(409,put(http,precoAntigo,atendente,reativar).statusCode());assertEquals(409,put(http,precoAntigo,gestor,reativar).statusCode());
    assertEquals(404,get(http,pecas,gestor).statusCode());
    for(var item:new ObjectMapper().readTree(get(http,base+"baixo",gestor).body()))assertNotEquals(3,item.path("pecaId").asInt());
    String lista="http://127.0.0.1:"+api.porta()+"/v1/pecas";assertEquals(403,get(http,lista,atendente).statusCode());
    var listaAtivos=new ObjectMapper().readTree(get(http,lista+"?aposId=0&limite=10",gestor).body());assertEquals(2,listaAtivos.size());for(var item:listaAtivos)assertNotEquals(3,item.path("id").asInt());
    assertEquals(1,new ObjectMapper().readTree(get(http,lista+"?aposId=1&limite=1",gestor).body()).size());assertEquals(400,get(http,lista+"?limite=0",gestor).statusCode());
    String servico="http://127.0.0.1:"+api.porta()+"/v1/servicos/30";
    String criarServico="{\"nome\":\"Revisão\",\"descricao\":\"Completa\",\"valorUnitario\":150.00,\"tempoEstimadoMinutos\":90,\"versaoEsperada\":0}";
    assertEquals(403,put(http,servico,atendente,criarServico).statusCode());assertEquals(200,put(http,servico,gestor,criarServico).statusCode());assertEquals(409,put(http,servico,gestor,criarServico).statusCode());
    var s=new ObjectMapper().readTree(get(http,servico,gestor).body());assertEquals("Revisão",s.path("nome").asText());assertEquals(90,s.path("tempoEstimadoMinutos").asInt());
    String atualizarServico="{\"nome\":\"Revisão maior\",\"descricao\":\"Completa\",\"valorUnitario\":180.00,\"tempoEstimadoMinutos\":120,\"versaoEsperada\":1}";
    assertEquals(200,put(http,servico,gestor,atualizarServico).statusCode());assertEquals(409,put(http,servico,gestor,atualizarServico).statusCode());
    assertEquals(400,put(http,servico,gestor,atualizarServico.replace("\"tempoEstimadoMinutos\":120","\"tempoEstimadoMinutos\":0").replace("\"versaoEsperada\":1","\"versaoEsperada\":2")).statusCode());
    assertEquals(200,delete(http,servico+"?versaoEsperada=2",gestor).statusCode());assertEquals(409,delete(http,servico+"?versaoEsperada=2",gestor).statusCode());assertEquals(404,get(http,servico,gestor).statusCode());assertFalse(new CadastroServicos(db).consultar(30).ativo());
    assertEquals(409,put(http,"http://127.0.0.1:"+api.porta()+"/v1/itens/SERVICO/30",atendente,"{\"descricao\":\"Tentativa\",\"preco\":180,\"ativo\":true,\"versaoEsperada\":3}").statusCode());
    assertTrue(new ObjectMapper().readTree(get(http,"http://127.0.0.1:"+api.porta()+"/v1/servicos",gestor).body()).isEmpty());
    String listaServicos="http://127.0.0.1:"+api.porta()+"/v1/servicos";
    assertEquals(200,put(http,listaServicos+"/1",gestor,criarServico).statusCode());
    String novoServico="{\"nome\":\"Troca de óleo\",\"descricao\":\"Completa\",\"valorUnitario\":75.50,\"tempoEstimadoMinutos\":30}";
    assertEquals(403,post(http,listaServicos,atendente,novoServico).statusCode());var respostaServico=post(http,listaServicos,gestor,novoServico);assertEquals(201,respostaServico.statusCode());
    var criadoServico=new ObjectMapper().readTree(respostaServico.body());assertEquals(2,criadoServico.path("id").asLong());assertEquals(1,criadoServico.path("versao").asLong());assertEquals("Troca de óleo",criadoServico.path("nome").asText());assertEquals(30,criadoServico.path("tempoEstimadoMinutos").asInt());
    assertEquals("Troca de óleo",new ObjectMapper().readTree(get(http,listaServicos+"/2",gestor).body()).path("nome").asText());
    String semVersao="{\"nome\":\"Troca revisada\",\"descricao\":\"Completa\",\"valorUnitario\":80.00,\"tempoEstimadoMinutos\":45}";
    var alteradoSemVersao=put(http,listaServicos+"/2",gestor,semVersao);assertEquals(200,alteradoSemVersao.statusCode());var dadosSemVersao=new ObjectMapper().readTree(alteradoSemVersao.body());assertEquals(2,dadosSemVersao.path("id").asLong());assertEquals(2,dadosSemVersao.path("versao").asLong());assertEquals("Troca revisada",dadosSemVersao.path("nome").asText());
    assertEquals(404,put(http,listaServicos+"/999999",gestor,semVersao).statusCode());
    assertEquals(204,delete(http,listaServicos+"/2",gestor).statusCode());assertEquals(404,get(http,listaServicos+"/2",gestor).statusCode());assertEquals(404,delete(http,listaServicos+"/2",gestor).statusCode());assertFalse(new CadastroServicos(db).consultar(2).ativo());
    assertEquals(404,put(http,listaServicos+"/2",gestor,semVersao).statusCode());
    String pecaExclusao="http://127.0.0.1:"+api.porta()+"/v1/pecas/90";assertEquals(200,put(http,pecaExclusao,gestor,criar).statusCode());
    String reporAnterior="{\"operacaoId\":\""+UUID.randomUUID()+"\",\"quantidade\":2}",baixaAnterior="{\"operacaoId\":\""+UUID.randomUUID()+"\",\"quantidade\":1,\"motivo\":\"Teste\"}";
    assertEquals(200,post(http,base+"90/reposicoes",gestor,reporAnterior).statusCode());assertEquals(200,post(http,base+"90/baixas",gestor,baixaAnterior).statusCode());
    assertEquals(204,delete(http,pecaExclusao,gestor).statusCode());assertEquals(404,get(http,pecaExclusao,gestor).statusCode());assertEquals(404,delete(http,pecaExclusao,gestor).statusCode());assertFalse(new CadastroPecas(db).consultar(90).ativo());
    assertEquals(404,get(http,base+"90",gestor).statusCode());assertEquals(404,get(http,base+"90/disponibilidade?quantidade=1",gestor).statusCode());
    assertEquals(404,put(http,base+"90/minimo",gestor,"{\"estoqueMinimo\":2}").statusCode());
    assertTrue(new ObjectMapper().readTree(post(http,base+"90/reposicoes",gestor,reporAnterior).body()).path("repeticao").asBoolean());assertTrue(new ObjectMapper().readTree(post(http,base+"90/baixas",gestor,baixaAnterior).body()).path("repeticao").asBoolean());
    assertEquals(404,post(http,base+"90/reposicoes",gestor,"{\"operacaoId\":\""+UUID.randomUUID()+"\",\"quantidade\":1}").statusCode());
    assertEquals(404,post(http,base+"90/baixas",gestor,"{\"operacaoId\":\""+UUID.randomUUID()+"\",\"quantidade\":1,\"motivo\":\"Teste\"}").statusCode());
    String atualizarExcluida="{\"nome\":\"Filtro\",\"valorUnitario\":20,\"quantidadeEstoque\":4}";assertEquals(404,put(http,pecaExclusao,gestor,atualizarExcluida).statusCode());assertEquals(404,put(http,"http://127.0.0.1:"+api.porta()+"/v1/pecas/999999",gestor,atualizarExcluida).statusCode());
    var resultadoExcluida=new PostgresReservaRepository(db).reservar(new br.com.dgcar.catalog.domain.ContextoSaga(UUID.randomUUID(),"teste",UUID.randomUUID()),UUID.randomUUID(),UUID.randomUUID(),100,1,java.util.List.of(new br.com.dgcar.catalog.domain.ReservaIntegral.Item(90,1)));assertFalse(resultadoExcluida.reservada());assertEquals(java.util.List.of(90L),resultadoExcluida.indisponiveis());
    String corridaExclusao="http://127.0.0.1:"+api.porta()+"/v1/pecas/91";assertEquals(200,put(http,corridaExclusao,gestor,criar).statusCode());
    String reposicaoCorrida="{\"operacaoId\":\""+UUID.randomUUID()+"\",\"quantidade\":2}";var corrida=java.util.concurrent.Executors.newFixedThreadPool(2);
    try{var partida=new java.util.concurrent.CountDownLatch(1);var exclui=corrida.submit(()->{partida.await();return delete(http,corridaExclusao,gestor).statusCode();});var repoe=corrida.submit(()->{partida.await();return post(http,base+"91/reposicoes",gestor,reposicaoCorrida).statusCode();});partida.countDown();assertEquals(204,exclui.get());int statusReposicao=repoe.get();assertTrue(java.util.List.of(200,404).contains(statusReposicao));assertEquals(statusReposicao==200?200:404,post(http,base+"91/reposicoes",gestor,reposicaoCorrida).statusCode());assertEquals(404,get(http,base+"91/disponibilidade?quantidade=1",gestor).statusCode());}
    finally{corrida.shutdownNow();}
    assertEquals(200,put(http,"http://127.0.0.1:"+api.porta()+"/v1/itens/SERVICO/31",atendente,"{\"descricao\":\"Serviço legado\",\"preco\":20,\"ativo\":true,\"versaoEsperada\":0}").statusCode());
    String incorporar="{\"nome\":\"Peça incorporada\",\"descricao\":\"Legada\",\"valorUnitario\":20.00,\"estoqueMinimo\":5,\"versaoEsperada\":1}";
    assertEquals(404,get(http,base+"2/disponibilidade?quantidade=1",gestor).statusCode());
    assertEquals(200,put(http,"http://127.0.0.1:"+api.porta()+"/v1/pecas/2",gestor,incorporar).statusCode());
    var saldoNovo=get(http,base+"2/disponibilidade?quantidade=1",gestor);assertEquals(200,saldoNovo.statusCode());assertEquals(0,new ObjectMapper().readTree(saldoNovo.body()).path("quantidadeDisponivel").asInt());
    assertEquals(200,put(http,"http://127.0.0.1:"+api.porta()+"/v1/pecas/1",gestor,incorporar).statusCode());
    try(var c=db.getConnection();var q=c.createStatement();var r=q.executeQuery("SELECT quantidade_estoque,quantidade_reservada FROM catalog_pecas WHERE id=1")){assertTrue(r.next());assertEquals(2,r.getInt(1));assertEquals(2,r.getInt(2));}
    String ajusteComReserva="{\"nome\":\"Peça incorporada\",\"descricao\":\"Legada\",\"valorUnitario\":20.00,\"estoqueMinimo\":5,\"versaoEsperada\":2,\"quantidadeEstoque\":1}";
    assertEquals(409,put(http,"http://127.0.0.1:"+api.porta()+"/v1/pecas/1",gestor,ajusteComReserva).statusCode());
    var preservada=new ObjectMapper().readTree(get(http,"http://127.0.0.1:"+api.porta()+"/v1/pecas/1",gestor).body());assertEquals(2,preservada.path("versao").asLong());assertEquals(2,preservada.path("quantidadeEstoque").asInt());
    assertEquals(200,put(http,"http://127.0.0.1:"+api.porta()+"/v1/pecas/1",gestor,ajusteComReserva.replace("\"quantidadeEstoque\":1","\"quantidadeEstoque\":3")).statusCode());
    var ajustada=new ObjectMapper().readTree(get(http,"http://127.0.0.1:"+api.porta()+"/v1/pecas/1",gestor).body());assertEquals(3,ajustada.path("versao").asLong());assertEquals(3,ajustada.path("quantidadeEstoque").asInt());assertEquals(2,ajustada.path("quantidadeReservada").asInt());
    String ajustarSemVersao="{\"nome\":\"Filtro revisado\",\"descricao\":\"Teste\",\"valorUnitario\":22,\"quantidadeEstoque\":1}";
    assertEquals(409,put(http,"http://127.0.0.1:"+api.porta()+"/v1/pecas/1",gestor,ajustarSemVersao).statusCode());
    var alteracao=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+api.porta()+"/v1/pecas/1")).header("Authorization",gestor).header("Content-Type","application/json").PUT(HttpRequest.BodyPublishers.ofString(ajustarSemVersao.replace("\"quantidadeEstoque\":1","\"quantidadeEstoque\":4"))).build(),HttpResponse.BodyHandlers.ofString());
    assertEquals(200,alteracao.statusCode());var novaPeca=new ObjectMapper().readTree(alteracao.body());assertEquals(4,novaPeca.path("versao").asLong());assertEquals(4,novaPeca.path("quantidadeEstoque").asInt());assertEquals(2,novaPeca.path("quantidadeReservada").asInt());assertEquals(5,novaPeca.path("estoqueMinimo").asInt());
    var concorrencia=java.util.concurrent.Executors.newFixedThreadPool(2);
    try{for(int id=4;id<14;id++){
     String item="http://127.0.0.1:"+api.porta()+"/v1/itens/PECA/"+id,administrativo="http://127.0.0.1:"+api.porta()+"/v1/pecas/"+id,reposicao=base+id+"/reposicoes";
     assertEquals(200,put(http,item,gestor,"{\"descricao\":\"Legada\",\"preco\":20,\"ativo\":true,\"versaoEsperada\":0}").statusCode());
     String pedido="{\"operacaoId\":\""+UUID.randomUUID()+"\",\"quantidade\":7}";var partida=new java.util.concurrent.CountDownLatch(1);
     var cadastro=concorrencia.submit(()->{partida.await();return put(http,administrativo,gestor,incorporar).statusCode();});
     var repor=concorrencia.submit(()->{partida.await();return post(http,reposicao,gestor,pedido).statusCode();});partida.countDown();assertEquals(200,cadastro.get());int primeiraReposicao=repor.get();assertTrue(java.util.List.of(200,404).contains(primeiraReposicao));if(primeiraReposicao==404)assertEquals(200,post(http,reposicao,gestor,pedido).statusCode());
     var repeticao=new ObjectMapper().readTree(post(http,reposicao,gestor,pedido).body());assertTrue(repeticao.path("repeticao").asBoolean());assertEquals(7,repeticao.path("estoqueResultante").asInt());
     var saldo=new ObjectMapper().readTree(get(http,base+id+"/disponibilidade?quantidade=7",gestor).body());assertEquals(7,saldo.path("quantidadeDisponivel").asInt());assertTrue(saldo.path("disponivel").asBoolean());
    }
    for(int id=14;id<24;id++){
     String item="http://127.0.0.1:"+api.porta()+"/v1/itens/PECA/"+id,administrativo="http://127.0.0.1:"+api.porta()+"/v1/pecas/"+id,minimo=base+id+"/minimo";
     assertEquals(200,put(http,item,gestor,"{\"descricao\":\"Legada\",\"preco\":20,\"ativo\":true,\"versaoEsperada\":0}").statusCode());var partida=new java.util.concurrent.CountDownLatch(1);
     var cadastro=concorrencia.submit(()->{partida.await();return put(http,administrativo,gestor,incorporar).statusCode();});var ajuste=concorrencia.submit(()->{partida.await();return put(http,minimo,gestor,"{\"estoqueMinimo\":9}").statusCode();});partida.countDown();
      assertEquals(200,cadastro.get());assertTrue(java.util.List.of(200,404,409).contains(ajuste.get()));var p=new ObjectMapper().readTree(get(http,administrativo,gestor).body());assertTrue((p.path("estoqueMinimo").asInt()==5&&p.path("versao").asInt()==2)||(p.path("estoqueMinimo").asInt()==9&&p.path("versao").asInt()==3));
    }}finally{concorrencia.shutdownNow();}
    try(var c=db.getConnection();var q=c.createStatement()){
     q.execute("INSERT INTO catalog_itens(tipo,referencia_id,versao) SELECT 'PECA',n,1 FROM generate_series(1000,1100) n");
     q.execute("INSERT INTO catalog_item_versoes(tipo,referencia_id,versao,descricao,preco_unitario,ativo) SELECT 'PECA',n,1,'Peça teste',10,true FROM generate_series(1000,1100) n");
     q.execute("INSERT INTO catalog_itens(tipo,referencia_id,versao) SELECT 'SERVICO',n,1 FROM generate_series(1000,1100) n");
     q.execute("INSERT INTO catalog_item_versoes(tipo,referencia_id,versao,descricao,preco_unitario,ativo) SELECT 'SERVICO',n,1,'Serviço teste',10,true FROM generate_series(1000,1100) n");
    }
    for(String tipo:java.util.List.of("pecas","servicos")){
     String rota="http://127.0.0.1:"+api.porta()+"/v1/"+tipo;var todos=new ObjectMapper().readTree(get(http,rota,gestor).body());int contagem=0;for(var item:todos)if(item.path("id").asLong()>=1000&&item.path("id").asLong()<=1100)contagem++;assertEquals(101,contagem);
     assertEquals(2,new ObjectMapper().readTree(get(http,rota+"?aposId=999&limite=2",gestor).body()).size());
    }
    var todosBaixos=new ObjectMapper().readTree(get(http,"http://127.0.0.1:"+api.porta()+"/v1/pecas/estoque-baixo",gestor).body());int totalBaixos=0;for(var item:todosBaixos)if(item.path("id").asLong()>=1000&&item.path("id").asLong()<=1100)totalBaixos++;assertEquals(101,totalBaixos);
    String movimentavel="http://127.0.0.1:"+api.porta()+"/v1/pecas/92";assertEquals(200,put(http,movimentavel,gestor,criar).statusCode());
    try(var c=db.getConnection();var q=c.createStatement()){q.execute("UPDATE catalog_pecas SET quantidade_reservada=2 WHERE id=92");}
    var disponibilidadeFase3=new ObjectMapper().readTree(get(http,movimentavel+"/disponibilidade?quantidade=3",gestor).body());assertEquals(2,disponibilidadeFase3.path("quantidadeDisponivel").asInt());assertFalse(disponibilidadeFase3.path("disponivel").asBoolean());
    assertEquals(409,patch(http,movimentavel+"/baixar-estoque?quantidade=3",gestor).statusCode());
    var baixaFase3=patch(http,movimentavel+"/baixar-estoque?quantidade=1",gestor);assertEquals(200,baixaFase3.statusCode());var aposBaixa=new ObjectMapper().readTree(baixaFase3.body());assertEquals(3,aposBaixa.path("quantidadeEstoque").asInt());assertEquals(2,aposBaixa.path("quantidadeReservada").asInt());
    var reporFase3=patch(http,movimentavel+"/repor-estoque?quantidade=2",gestor);assertEquals(200,reporFase3.statusCode());assertEquals(5,new ObjectMapper().readTree(reporFase3.body()).path("quantidadeEstoque").asInt());
    assertEquals(200,patch(http,movimentavel+"/repor-estoque?quantidade=2",gestor).statusCode());assertEquals(7,new CadastroPecas(db).consultar(92).quantidadeEstoque());
    try(var c=db.getConnection();var q=c.createStatement();var r=q.executeQuery("SELECT (SELECT count(*) FROM catalog_reposicoes WHERE peca_id=92 AND evento_id IS NOT NULL),(SELECT count(*) FROM catalog_baixas_administrativas WHERE peca_id=92)")){assertTrue(r.next());assertEquals(2,r.getInt(1));assertEquals(1,r.getInt(2));}
    assertEquals(204,delete(http,movimentavel,gestor).statusCode());assertEquals(404,patch(http,movimentavel+"/repor-estoque?quantidade=1",gestor).statusCode());
    var pecaDecimal=new CadastroPecas(db).criar("Peça decimal",null,new java.math.BigDecimal("10.125"),1,5);assertEquals(new java.math.BigDecimal("10.13"),pecaDecimal.valorUnitario());assertEquals(new java.math.BigDecimal("10.13"),new CadastroPecas(db).consultar(pecaDecimal.id()).valorUnitario());
    var servicoDecimal=new CadastroServicos(db).criar("Serviço decimal",null,new java.math.BigDecimal("20.125"),null);assertEquals(new java.math.BigDecimal("20.13"),servicoDecimal.valorUnitario());assertEquals(new java.math.BigDecimal("20.13"),new CadastroServicos(db).consultar(servicoDecimal.id()).valorUnitario());
   }
  }finally{try(var c=admin.getConnection();var q=c.createStatement()){q.execute("DROP SCHEMA "+schema+" CASCADE");}}
 }
 private static String token(java.security.KeyPair keys,String perfil)throws Exception{Instant now=Instant.now();var c=new JWTClaimsSet.Builder().issuer("iss").audience("aud").subject(UUID.randomUUID().toString()).jwtID(UUID.randomUUID().toString()).issueTime(Date.from(now)).notBeforeTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(300))).claim("perfil",perfil).build();var jwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt")).keyID("kid").build(),c);jwt.sign(new RSASSASigner((RSAPrivateKey)keys.getPrivate()));return "Bearer "+jwt.serialize();}
 private static HttpResponse<String> get(HttpClient h,String url,String token)throws Exception{var q=HttpRequest.newBuilder(URI.create(url));if(token!=null)q.header("Authorization",token);return h.send(q.GET().build(),HttpResponse.BodyHandlers.ofString());}
 private static HttpResponse<String> put(HttpClient h,String url,String token,String body)throws Exception{return h.send(HttpRequest.newBuilder(URI.create(url)).header("Authorization",token).header("Content-Type","application/json").PUT(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());}
 private static HttpResponse<String> post(HttpClient h,String url,String token,String body)throws Exception{return h.send(HttpRequest.newBuilder(URI.create(url)).header("Authorization",token).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());}
 private static HttpResponse<String> delete(HttpClient h,String url,String token)throws Exception{return h.send(HttpRequest.newBuilder(URI.create(url)).header("Authorization",token).DELETE().build(),HttpResponse.BodyHandlers.ofString());}
 private static HttpResponse<String> patch(HttpClient h,String url,String token)throws Exception{return h.send(HttpRequest.newBuilder(URI.create(url)).header("Authorization",token).method("PATCH",HttpRequest.BodyPublishers.noBody()).build(),HttpResponse.BodyHandlers.ofString());}
}
