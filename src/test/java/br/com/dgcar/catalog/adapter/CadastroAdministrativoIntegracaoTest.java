package br.com.dgcar.catalog.adapter;

import static org.junit.jupiter.api.Assertions.*;
import br.com.dgcar.catalog.security.AutorizadorLocal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.*;
import java.net.URI;
import java.net.http.*;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers class CadastroAdministrativoIntegracaoTest {
 @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
 @Test void cadastroAtualizacaoEstoqueEExclusaoPreservamHistorico()throws Exception{
  var db=new PGSimpleDataSource();db.setURL(postgres.getJdbcUrl());db.setUser(postgres.getUsername());db.setPassword(postgres.getPassword());MigracoesCatalog.aplicar(db);
  var gerador=KeyPairGenerator.getInstance("RSA");gerador.initialize(2048);var par=gerador.generateKeyPair();var auth=new AutorizadorLocal((RSAPublicKey)par.getPublic(),"iss","aud","kid",Clock.systemUTC());var agora=Instant.now();var claims=new JWTClaimsSet.Builder().issuer("iss").audience("aud").subject(UUID.randomUUID().toString()).jwtID(UUID.randomUUID().toString()).issueTime(Date.from(agora)).notBeforeTime(Date.from(agora)).expirationTime(Date.from(agora.plusSeconds(300))).claim("perfil","GESTOR").build();var jwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt")).keyID("kid").build(),claims);jwt.sign(new RSASSASigner(par.getPrivate()));String token="Bearer "+jwt.serialize();var http=HttpClient.newHttpClient();var json=new ObjectMapper();
  try(var api=ApiLocalCatalog.iniciar(new ConsultaReservaOperacional(db),new PostgresPrecosRepository(db),new ConsultaEstoque(db),0,auth,"127.0.0.1")){
   String base="http://127.0.0.1:"+api.porta();var peca=enviar(http,base+"/v1/pecas",token,"POST","{\"nome\":\"Filtro\",\"descricao\":\"Óleo\",\"valorUnitario\":25.50,\"quantidadeEstoque\":5,\"estoqueMinimo\":3}");assertEquals(201,peca.statusCode());long pecaId=json.readTree(peca.body()).path("id").asLong();assertTrue(pecaId>0);
   var servico=enviar(http,base+"/v1/servicos",token,"POST","{\"nome\":\"Revisão\",\"descricao\":\"Completa\",\"valorUnitario\":120.00,\"tempoEstimadoMinutos\":60}");assertEquals(201,servico.statusCode());long servicoId=json.readTree(servico.body()).path("id").asLong();assertTrue(servicoId>0);
   String p=base+"/v1/pecas/"+pecaId,s=base+"/v1/servicos/"+servicoId;assertEquals("Filtro",json.readTree(enviar(http,p,token,"GET",null).body()).path("nome").asText());assertEquals("Revisão",json.readTree(enviar(http,s,token,"GET",null).body()).path("nome").asText());
   assertEquals(200,enviar(http,p,token,"PUT","{\"nome\":\"Filtro novo\",\"descricao\":\"Óleo\",\"valorUnitario\":30.00,\"quantidadeEstoque\":5,\"estoqueMinimo\":3}").statusCode());assertEquals(200,enviar(http,s,token,"PUT","{\"nome\":\"Revisão nova\",\"descricao\":\"Completa\",\"valorUnitario\":140.00,\"tempoEstimadoMinutos\":90}").statusCode());
   assertEquals(200,enviar(http,p+"/baixar-estoque?quantidade=3",token,"PATCH",null).statusCode());assertEquals(2,json.readTree(enviar(http,p,token,"GET",null).body()).path("quantidadeEstoque").asInt());assertTrue(contem(json.readTree(enviar(http,base+"/v1/pecas/estoque-baixo",token,"GET",null).body()),pecaId));assertTrue(json.readTree(enviar(http,p+"/disponibilidade?quantidade=2",token,"GET",null).body()).path("disponivel").asBoolean());assertFalse(json.readTree(enviar(http,p+"/disponibilidade?quantidade=3",token,"GET",null).body()).path("disponivel").asBoolean());assertEquals(200,enviar(http,p+"/repor-estoque?quantidade=4",token,"PATCH",null).statusCode());assertEquals(6,json.readTree(enviar(http,p,token,"GET",null).body()).path("quantidadeEstoque").asInt());assertFalse(contem(json.readTree(enviar(http,base+"/v1/pecas/estoque-baixo",token,"GET",null).body()),pecaId));
   assertTrue(contem(json.readTree(enviar(http,base+"/v1/pecas",token,"GET",null).body()),pecaId));assertTrue(contem(json.readTree(enviar(http,base+"/v1/servicos",token,"GET",null).body()),servicoId));assertEquals(204,enviar(http,p,token,"DELETE",null).statusCode());assertEquals(204,enviar(http,s,token,"DELETE",null).statusCode());assertEquals(404,enviar(http,p,token,"GET",null).statusCode());assertEquals(404,enviar(http,s,token,"GET",null).statusCode());assertFalse(contem(json.readTree(enviar(http,base+"/v1/pecas",token,"GET",null).body()),pecaId));assertFalse(contem(json.readTree(enviar(http,base+"/v1/servicos",token,"GET",null).body()),servicoId));
   try(var c=db.getConnection();var q=c.prepareStatement("SELECT count(*),count(*) FILTER (WHERE ativo) FROM catalog_item_versoes WHERE tipo=? AND referencia_id=?")){for(var tipo:List.of("PECA","SERVICO")){q.setString(1,tipo);q.setLong(2,tipo.equals("PECA")?pecaId:servicoId);try(var r=q.executeQuery()){assertTrue(r.next());assertTrue(r.getInt(1)>=3);assertTrue(r.getInt(2)>=2);}}}
  }
 }
 @Test void identificadoresGeradosUltrapassamColisoesEFuncionamEmConcorrencia()throws Exception{
  var db=new PGSimpleDataSource();db.setURL(postgres.getJdbcUrl());db.setUser(postgres.getUsername());db.setPassword(postgres.getPassword());MigracoesCatalog.aplicar(db);
  try(var c=db.getConnection();var s=c.createStatement()){
   s.execute("INSERT INTO catalog_itens(tipo,referencia_id,versao) SELECT t.tipo,n,1 FROM (VALUES ('PECA'),('SERVICO')) t(tipo) CROSS JOIN generate_series(5000,6004) n");
   s.execute("INSERT INTO catalog_pecas(id,quantidade_estoque) VALUES (6005,7)");
   s.execute("SELECT setval('catalog_peca_id_seq',5000,false)");s.execute("SELECT setval('catalog_servico_id_seq',5000,false)");
  }
  var pecas=new CadastroPecas(db);var servicos=new CadastroServicos(db);var executor=java.util.concurrent.Executors.newFixedThreadPool(8);var inicio=new java.util.concurrent.CountDownLatch(1);
  try{
   var tarefas=new ArrayList<java.util.concurrent.Future<Long>>();
   for(int i=0;i<4;i++)tarefas.add(executor.submit(()->{inicio.await();return pecas.criar("Filtro",null,new java.math.BigDecimal("12.00"),1,5).id();}));
   for(int i=0;i<4;i++)tarefas.add(executor.submit(()->{inicio.await();return servicos.criar("Revisão",null,new java.math.BigDecimal("20.00"),30).id();}));
   inicio.countDown();var idsPecas=new HashSet<Long>();var idsServicos=new HashSet<Long>();for(int i=0;i<tarefas.size();i++){long id=tarefas.get(i).get(45,java.util.concurrent.TimeUnit.SECONDS);assertTrue(id>6004);(i<4?idsPecas:idsServicos).add(id);}assertEquals(4,idsPecas.size());assertEquals(4,idsServicos.size());assertFalse(idsPecas.contains(6005L));
   try(var c=db.getConnection();var q=c.prepareStatement("SELECT quantidade_estoque FROM catalog_pecas WHERE id=6005");var r=q.executeQuery()){assertTrue(r.next());assertEquals(7,r.getInt(1));}
  }finally{executor.shutdownNow();}
 }
 @Test void aumentoPeloCadastroSinalizaReposicaoAtomicamente()throws Exception{
  var db=new PGSimpleDataSource();db.setURL(postgres.getJdbcUrl());db.setUser(postgres.getUsername());db.setPassword(postgres.getPassword());MigracoesCatalog.aplicar(db);
  var cadastro=new CadastroPecas(db);var valor=new java.math.BigDecimal("12.00");var p=cadastro.criar("Peça",null,valor,2,5);long id=p.id();
  var maior=new CadastroPecas.Dados("Peça",null,valor,null,5,null,5);var atualizada=cadastro.atualizar(id,maior);assertEquals(5,atualizada.quantidadeEstoque());
  cadastro.atualizar(id,maior);assertEquals(1,contarReposicoes(db,id));
  var reduzida=cadastro.atualizar(id,new CadastroPecas.Dados("Peça",null,valor,null,5,null,4));assertEquals(1,contarReposicoes(db,id));
  long versao=cadastro.salvar(id,new CadastroPecas.Dados("Peça",null,valor,null,5,reduzida.versao(),6));assertEquals(2,contarReposicoes(db,id));
  try(var c=db.getConnection();var q=c.prepareStatement("SELECT quantidade,estoque_resultante,evento_id IS NOT NULL,publicado_em IS NULL FROM catalog_reposicoes WHERE peca_id=? ORDER BY estoque_resultante")){q.setLong(1,id);try(var r=q.executeQuery()){assertTrue(r.next());assertEquals(3,r.getInt(1));assertEquals(5,r.getInt(2));assertTrue(r.getBoolean(3));assertTrue(r.getBoolean(4));assertTrue(r.next());assertEquals(2,r.getInt(1));assertEquals(6,r.getInt(2));assertFalse(r.next());}}
  try(var c=db.getConnection();var s=c.createStatement()){s.execute("ALTER TABLE catalog_reposicoes ADD CONSTRAINT rejeitar_sinal_teste CHECK (quantidade<>4) NOT VALID");}
  try{assertThrows(java.sql.SQLException.class,()->cadastro.salvar(id,new CadastroPecas.Dados("Peça",null,valor,null,5,versao,10)));assertEquals(6,cadastro.consultar(id).quantidadeEstoque());assertEquals(versao,cadastro.consultar(id).versao());assertEquals(2,contarReposicoes(db,id));}
  finally{try(var c=db.getConnection();var s=c.createStatement()){s.execute("ALTER TABLE catalog_reposicoes DROP CONSTRAINT rejeitar_sinal_teste");}}
 }
 private static int contarReposicoes(PGSimpleDataSource db,long id)throws Exception{try(var c=db.getConnection();var q=c.prepareStatement("SELECT count(*) FROM catalog_reposicoes WHERE peca_id=?")){q.setLong(1,id);try(var r=q.executeQuery()){assertTrue(r.next());return r.getInt(1);}}}
 private static boolean contem(com.fasterxml.jackson.databind.JsonNode lista,long id){for(var item:lista)if(item.path("id").asLong()==id)return true;return false;}
 private static HttpResponse<String> enviar(HttpClient http,String url,String token,String metodo,String corpo)throws Exception{var b=HttpRequest.newBuilder(URI.create(url)).header("Authorization",token);if(corpo!=null)b.header("Content-Type","application/json");return http.send(b.method(metodo,corpo==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(corpo)).build(),HttpResponse.BodyHandlers.ofString());}
}
