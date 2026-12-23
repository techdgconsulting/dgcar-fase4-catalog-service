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
import java.security.interfaces.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers class CadastroPrecosLocalTest {
 @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
 @Test void registraVersoesComAutorizacaoEProtegeConcorrencia()throws Exception{
  var db=new PGSimpleDataSource();db.setURL(postgres.getJdbcUrl());db.setUser(postgres.getUsername());db.setPassword(postgres.getPassword());MigracoesCatalog.aplicar(db);
  var g=KeyPairGenerator.getInstance("RSA");g.initialize(2048);var kp=g.generateKeyPair();var auth=new AutorizadorLocal((RSAPublicKey)kp.getPublic(),"iss","aud","kid",Clock.systemUTC());
  var now=Instant.now();var claims=new JWTClaimsSet.Builder().issuer("iss").audience("aud").subject(UUID.randomUUID().toString()).jwtID(UUID.randomUUID().toString()).issueTime(Date.from(now)).notBeforeTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(300))).claim("perfil","GESTOR").build();
  var jwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt")).keyID("kid").build(),claims);jwt.sign(new RSASSASigner((RSAPrivateKey)kp.getPrivate()));String token="Bearer "+jwt.serialize();
  var repo=new PostgresPrecosRepository(db);var http=HttpClient.newHttpClient();
  assertThrows(IllegalArgumentException.class,()->ApiLocalCatalog.iniciar(new ConsultaReservaOperacional(db),repo,new ConsultaEstoque(db),0,auth,"localhost"));
  try(var api=ApiLocalCatalog.iniciar(new ConsultaReservaOperacional(db),repo,new ConsultaEstoque(db),0,auth,"0.0.0.0")){
   String base="http://127.0.0.1:"+api.porta();String caminho="/v1/itens/SERVICO/10";
   java.util.function.BiFunction<String,String,HttpRequest> put=(rota,corpo)->HttpRequest.newBuilder(URI.create(base+rota)).header("Authorization",token).header("Content-Type","application/json").PUT(HttpRequest.BodyPublishers.ofString(corpo)).build();
   String inicial="{\"descricao\":\"Troca\",\"preco\":75.50,\"ativo\":true,\"versaoEsperada\":0}";
   assertEquals(401,http.send(HttpRequest.newBuilder(URI.create(base+caminho)).PUT(HttpRequest.BodyPublishers.ofString(inicial)).build(),HttpResponse.BodyHandlers.ofString()).statusCode());
   var resposta=http.send(put.apply(caminho,inicial),HttpResponse.BodyHandlers.ofString());assertEquals(200,resposta.statusCode());assertEquals(1,new ObjectMapper().readTree(resposta.body()).get("versao").asInt());assertEquals("no-store",resposta.headers().firstValue("Cache-Control").orElseThrow());
   assertEquals(409,http.send(put.apply(caminho,inicial),HttpResponse.BodyHandlers.ofString()).statusCode());
   String atual="{\"descricao\":\"Troca revisada\",\"preco\":80.00,\"ativo\":true,\"versaoEsperada\":1}";
   assertEquals(2,new ObjectMapper().readTree(http.send(put.apply(caminho,atual),HttpResponse.BodyHandlers.ofString()).body()).get("versao").asInt());
   var item=repo.consultar(List.of(new PostgresPrecosRepository.Referencia(PostgresPrecosRepository.Tipo.SERVICO,10,1))).itens().get(0);assertEquals("Troca revisada",item.descricao());assertEquals(2,item.versao());
   var consulta=http.send(HttpRequest.newBuilder(URI.create(base+caminho)).header("Authorization",token).GET().build(),HttpResponse.BodyHandlers.ofString());
   assertEquals(200,consulta.statusCode());var atualJson=new ObjectMapper().readTree(consulta.body());assertEquals("SERVICO",atualJson.get("tipo").asText());assertEquals(10,atualJson.get("id").asLong());assertEquals(2,atualJson.get("versao").asInt());assertTrue(atualJson.get("ativo").asBoolean());assertEquals("Troca revisada",atualJson.get("descricao").asText());
   String inativar="{\"descricao\":\"Troca revisada\",\"preco\":80.00,\"ativo\":false,\"versaoEsperada\":2}";
   assertEquals(200,http.send(put.apply(caminho,inativar),HttpResponse.BodyHandlers.ofString()).statusCode());
   var inativo=http.send(HttpRequest.newBuilder(URI.create(base+caminho)).header("Authorization",token).GET().build(),HttpResponse.BodyHandlers.ofString());assertFalse(new ObjectMapper().readTree(inativo.body()).get("ativo").asBoolean());
   repo.registrar(PostgresPrecosRepository.Tipo.SERVICO,12,0,"Outro",new java.math.BigDecimal("10.00"),true);
   repo.registrar(PostgresPrecosRepository.Tipo.PECA,13,0,"Peça",new java.math.BigDecimal("5.00"),true);
   java.util.function.Function<String,HttpRequest> get=rota->HttpRequest.newBuilder(URI.create(base+rota)).header("Authorization",token).GET().build();
   var primeira=http.send(get.apply("/v1/itens/SERVICO?limite=1"),HttpResponse.BodyHandlers.ofString());
   assertEquals(200,primeira.statusCode());assertEquals("no-store",primeira.headers().firstValue("Cache-Control").orElseThrow());
   var pagina=new ObjectMapper().readTree(primeira.body());assertEquals(1,pagina.size());assertEquals(10,pagina.get(0).get("id").asLong());assertFalse(pagina.get(0).get("ativo").asBoolean());
   var proxima=new ObjectMapper().readTree(http.send(get.apply("/v1/itens/SERVICO?aposId=10&limite=1"),HttpResponse.BodyHandlers.ofString()).body());assertEquals(12,proxima.get(0).get("id").asLong());
   var pecas=new ObjectMapper().readTree(http.send(get.apply("/v1/itens/PECA"),HttpResponse.BodyHandlers.ofString()).body());assertEquals(1,pecas.size());assertEquals(13,pecas.get(0).get("id").asLong());
   String operacao=UUID.randomUUID().toString(),reposicao="{\"operacaoId\":\""+operacao+"\",\"quantidade\":5}";
   java.util.function.BiFunction<String,String,HttpRequest> post=(rota,corpo)->HttpRequest.newBuilder(URI.create(base+rota)).header("Authorization",token).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(corpo)).build();
   String pecaManual="{\"nome\":\"Manual\",\"descricao\":\"Teste\",\"valorUnitario\":10,\"quantidadeInicial\":2,\"estoqueMinimo\":5,\"versaoEsperada\":0}";
   assertEquals(200,http.send(put.apply("/v1/pecas/1",pecaManual),HttpResponse.BodyHandlers.ofString()).statusCode());
   String pecaNova="{\"nome\":\"Filtro\",\"descricao\":\"Peça\",\"valorUnitario\":12.50,\"quantidadeEstoque\":3}";
   var criada=http.send(post.apply("/v1/pecas",pecaNova),HttpResponse.BodyHandlers.ofString());assertEquals(201,criada.statusCode());var dadosCriados=new ObjectMapper().readTree(criada.body());assertEquals(2,dadosCriados.path("id").asLong());assertEquals(5,dadosCriados.path("estoqueMinimo").asInt());assertTrue(dadosCriados.path("estoqueBaixo").asBoolean());assertEquals(3,repoPeca(db,2).quantidadeEstoque());
   var primeiraReposicao=http.send(post.apply("/v1/estoque/13/reposicoes",reposicao),HttpResponse.BodyHandlers.ofString());
   assertEquals(200,primeiraReposicao.statusCode());var saldoReposicao=new ObjectMapper().readTree(primeiraReposicao.body());assertEquals(5,saldoReposicao.get("estoqueResultante").asInt());assertFalse(saldoReposicao.get("repeticao").asBoolean());
   var repetida=http.send(post.apply("/v1/estoque/13/reposicoes",reposicao),HttpResponse.BodyHandlers.ofString());assertEquals(200,repetida.statusCode());assertTrue(new ObjectMapper().readTree(repetida.body()).get("repeticao").asBoolean());
   assertEquals(409,http.send(post.apply("/v1/estoque/13/reposicoes","{\"operacaoId\":\""+operacao+"\",\"quantidade\":6}"),HttpResponse.BodyHandlers.ofString()).statusCode());
   assertEquals(404,http.send(post.apply("/v1/estoque/99/reposicoes","{\"operacaoId\":\""+UUID.randomUUID()+"\",\"quantidade\":1}"),HttpResponse.BodyHandlers.ofString()).statusCode());
   assertEquals(400,http.send(post.apply("/v1/estoque/13/reposicoes","{\"operacaoId\":\""+UUID.randomUUID()+"\",\"quantidade\":0}"),HttpResponse.BodyHandlers.ofString()).statusCode());
   assertEquals(400,http.send(post.apply("/v1/estoque/13/reposicoes","{\"operacaoId\":\"invalido\",\"quantidade\":1}"),HttpResponse.BodyHandlers.ofString()).statusCode());
   var saldo=http.send(get.apply("/v1/estoque/13"),HttpResponse.BodyHandlers.ofString());assertEquals(5,new ObjectMapper().readTree(saldo.body()).get("quantidadeDisponivel").asInt());
   var mecanicoClaims=new JWTClaimsSet.Builder().issuer("iss").audience("aud").subject(UUID.randomUUID().toString()).jwtID(UUID.randomUUID().toString()).issueTime(Date.from(now)).notBeforeTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(300))).claim("perfil","MECANICO").build();var mecanicoJwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt")).keyID("kid").build(),mecanicoClaims);mecanicoJwt.sign(new RSASSASigner((RSAPrivateKey)kp.getPrivate()));String mecanico="Bearer "+mecanicoJwt.serialize();
   for(String rota:List.of("/v1/itens/SERVICO/10","/v1/itens/PECA/13","/v1/estoque/13"))assertEquals(200,http.send(HttpRequest.newBuilder(URI.create(base+rota)).header("Authorization",mecanico).GET().build(),HttpResponse.BodyHandlers.ofString()).statusCode());
   assertEquals(403,http.send(HttpRequest.newBuilder(URI.create(base+"/v1/itens/PECA")).header("Authorization",mecanico).GET().build(),HttpResponse.BodyHandlers.ofString()).statusCode());
   assertEquals(403,http.send(HttpRequest.newBuilder(URI.create(base+caminho)).header("Authorization",mecanico).header("Content-Type","application/json").PUT(HttpRequest.BodyPublishers.ofString(inicial)).build(),HttpResponse.BodyHandlers.ofString()).statusCode());
   assertEquals(403,http.send(HttpRequest.newBuilder(URI.create(base+"/v1/estoque/13/reposicoes")).header("Authorization",mecanico).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(reposicao)).build(),HttpResponse.BodyHandlers.ofString()).statusCode());
   var vazia=new ObjectMapper().readTree(http.send(get.apply("/v1/itens/SERVICO?aposId=12"),HttpResponse.BodyHandlers.ofString()).body());assertEquals(0,vazia.size());
   for(String q:List.of("?limite=0","?limite=101","?aposId=-1","?limite=1&limite=2","?x=1"))assertEquals(400,http.send(get.apply("/v1/itens/SERVICO"+q),HttpResponse.BodyHandlers.ofString()).statusCode());
   assertEquals(404,http.send(HttpRequest.newBuilder(URI.create(base+"/v1/itens/PECA/99")).header("Authorization",token).GET().build(),HttpResponse.BodyHandlers.ofString()).statusCode());
   assertEquals(400,http.send(HttpRequest.newBuilder(URI.create(base+"/v1/itens/PECA/999999999999999999999")).header("Authorization",token).GET().build(),HttpResponse.BodyHandlers.ofString()).statusCode());
   assertEquals(404,http.send(put.apply("/v1/itens/INVALIDO/10",inicial),HttpResponse.BodyHandlers.ofString()).statusCode());
   assertEquals(400,http.send(put.apply("/v1/itens/PECA/999999999999999999999",inicial),HttpResponse.BodyHandlers.ofString()).statusCode());
   for(String corpo:List.of("{}","null","{\"descricao\":\"X\",\"preco\":1.001,\"ativo\":true,\"versaoEsperada\":0}","{\"descricao\":\"X\",\"preco\":1,\"ativo\":true,\"versaoEsperada\":0,\"extra\":1}"))assertEquals(400,http.send(put.apply("/v1/itens/PECA/11",corpo),HttpResponse.BodyHandlers.ofString()).statusCode());
   assertEquals(413,http.send(put.apply(caminho,"x".repeat(4097)),HttpResponse.BodyHandlers.ofString()).statusCode());
   assertEquals(405,http.send(HttpRequest.newBuilder(URI.create(base+caminho)).header("Authorization",token).POST(HttpRequest.BodyPublishers.noBody()).build(),HttpResponse.BodyHandlers.ofString()).statusCode());
   assertEquals(415,http.send(HttpRequest.newBuilder(URI.create(base+caminho)).header("Authorization",token).PUT(HttpRequest.BodyPublishers.ofString(inicial)).build(),HttpResponse.BodyHandlers.ofString()).statusCode());
  }
 }
 private static CadastroPecas.Peca repoPeca(PGSimpleDataSource db,long id)throws Exception{return new CadastroPecas(db).consultar(id);}
}
