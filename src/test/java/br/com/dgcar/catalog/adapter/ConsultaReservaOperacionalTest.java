package br.com.dgcar.catalog.adapter;

import br.com.dgcar.catalog.domain.ContextoSaga;
import br.com.dgcar.catalog.domain.ReservaIntegral.Item;
import br.com.dgcar.catalog.security.AutorizadorLocal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.*;
import java.security.KeyPairGenerator;
import java.security.interfaces.*;
import java.time.*;
import java.util.*;
import java.net.*;
import java.net.http.*;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers class ConsultaReservaOperacionalTest {
 @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
 @Test void consultaReservaEMovimentosAutenticaOperador()throws Exception{
  var db=new PGSimpleDataSource();db.setURL(postgres.getJdbcUrl());db.setUser(postgres.getUsername());db.setPassword(postgres.getPassword());MigracoesCatalog.aplicar(db);try(var c=db.getConnection();var s=c.createStatement()){s.execute("INSERT INTO catalog_pecas(id,quantidade_estoque) VALUES (1,10)");}
  UUID os=UUID.randomUUID(),saga=UUID.randomUUID(),reservaOp=UUID.randomUUID(),cmd=UUID.randomUUID(),mov=UUID.randomUUID();var reserva=new PostgresReservaRepository(db).reservar(new ContextoSaga(saga,"corr",UUID.randomUUID()),reservaOp,os,1,1,List.of(new Item(1,3))).reservaId();new PostgresMovimentoReservaRepository(db).consumir(new ContextoSaga(saga,"corr",cmd),mov,reserva,os,List.of(new Item(1,2)));
  var g=KeyPairGenerator.getInstance("RSA");g.initialize(2048);var kp=g.generateKeyPair();var auth=new AutorizadorLocal((RSAPublicKey)kp.getPublic(),"iss","aud","kid",Clock.systemUTC());var now=Instant.now();var claims=new JWTClaimsSet.Builder().issuer("iss").audience("aud").subject(UUID.randomUUID().toString()).jwtID(UUID.randomUUID().toString()).issueTime(Date.from(now)).notBeforeTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(300))).claim("perfil","ATENDENTE").build();var jwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt")).keyID("kid").build(),claims);jwt.sign(new RSASSASigner((RSAPrivateKey)kp.getPrivate()));String token="Bearer "+jwt.serialize();
  try(var api=ApiLocalCatalog.iniciar(new ConsultaReservaOperacional(db),0,auth)){var h=HttpClient.newHttpClient();var uri=URI.create("http://127.0.0.1:"+api.porta()+"/v1/reservas/"+reserva);assertEquals(401,h.send(HttpRequest.newBuilder(uri).GET().build(),HttpResponse.BodyHandlers.discarding()).statusCode());var response=h.send(HttpRequest.newBuilder(uri).header("Authorization",token).GET().build(),HttpResponse.BodyHandlers.ofString());assertEquals(200,response.statusCode());var n=new ObjectMapper().readTree(response.body());assertEquals(os.toString(),n.path("osId").asText());assertEquals(saga.toString(),n.path("sagaId").asText());assertEquals(2,n.path("itens").get(0).path("consumida").asInt());assertEquals(1,n.path("itens").get(0).path("saldo").asInt());var m=n.path("movimentos").get(0);assertEquals(mov.toString(),m.path("operacaoId").asText());assertTrue(m.path("concluida").asBoolean());assertEquals(cmd.toString(),m.path("evento").path("causationId").asText());assertEquals("PecasBaixadas",m.path("evento").path("type").asText());assertEquals(404,h.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+api.porta()+"/v1/reservas/"+UUID.randomUUID())).header("Authorization",token).GET().build(),HttpResponse.BodyHandlers.discarding()).statusCode());}
  try(var api=ApiLocalCatalog.iniciar(new ConsultaReservaOperacional(db),null,new ConsultaEstoque(db),0,auth)){
   var h=HttpClient.newHttpClient();String base="http://127.0.0.1:"+api.porta();var uri=URI.create(base+"/v1/estoque/1");
   assertEquals(401,h.send(HttpRequest.newBuilder(uri).GET().build(),HttpResponse.BodyHandlers.discarding()).statusCode());
   var response=h.send(HttpRequest.newBuilder(uri).header("Authorization",token).GET().build(),HttpResponse.BodyHandlers.ofString());
   assertEquals(200,response.statusCode());assertEquals("no-store",response.headers().firstValue("Cache-Control").orElseThrow());var n=new ObjectMapper().readTree(response.body());
   assertEquals(1,n.get("pecaId").asLong());assertEquals(8,n.get("quantidadeEstoque").asInt());assertEquals(1,n.get("quantidadeReservada").asInt());assertEquals(7,n.get("quantidadeDisponivel").asInt());
   assertEquals(404,h.send(HttpRequest.newBuilder(URI.create(base+"/v1/estoque/999")).header("Authorization",token).GET().build(),HttpResponse.BodyHandlers.discarding()).statusCode());
   assertEquals(404,h.send(HttpRequest.newBuilder(URI.create(base+"/v1/estoque/1?x=1")).header("Authorization",token).GET().build(),HttpResponse.BodyHandlers.discarding()).statusCode());
   assertEquals(400,h.send(HttpRequest.newBuilder(URI.create(base+"/v1/estoque/999999999999999999999")).header("Authorization",token).GET().build(),HttpResponse.BodyHandlers.discarding()).statusCode());
   assertEquals(405,h.send(HttpRequest.newBuilder(uri).header("Authorization",token).POST(HttpRequest.BodyPublishers.noBody()).build(),HttpResponse.BodyHandlers.discarding()).statusCode());
   assertThrows(IllegalArgumentException.class,()->new ConsultaEstoque(db).consultar(0));
  }
 }
}
