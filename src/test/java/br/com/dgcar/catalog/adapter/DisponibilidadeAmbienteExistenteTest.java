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

@Testcontainers
class DisponibilidadeAmbienteExistenteTest {
 @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
 @Test void disponibilidadeConsideraReservas()throws Exception{
  var db=new PGSimpleDataSource();db.setURL(postgres.getJdbcUrl());db.setUser(postgres.getUsername());db.setPassword(postgres.getPassword());Flyway.configure().dataSource(db).load().migrate();
  try(var c=db.getConnection();var q=c.createStatement()){q.execute("INSERT INTO catalog_pecas(id,quantidade_estoque,quantidade_reservada) VALUES (1,10,3)");}
  long id;int disponivel;try(var c=db.getConnection();var q=c.createStatement();var r=q.executeQuery("SELECT id,quantidade_estoque-quantidade_reservada FROM catalog_pecas WHERE quantidade_reservada>0 AND quantidade_estoque-quantidade_reservada BETWEEN 1 AND 2147483646 ORDER BY id LIMIT 1")){assertTrue(r.next(),"Banco de teste precisa de uma peça disponível com reserva");id=r.getLong(1);disponivel=r.getInt(2);}
  var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(2048);var keys=generator.generateKeyPair();var auth=new AutorizadorLocal((RSAPublicKey)keys.getPublic(),"iss","aud","kid",Clock.systemUTC());
  var now=Instant.now();var claims=new JWTClaimsSet.Builder().issuer("iss").audience("aud").subject(UUID.randomUUID().toString()).jwtID(UUID.randomUUID().toString()).issueTime(Date.from(now)).notBeforeTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(300))).claim("perfil","GESTOR").build();
  var jwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt")).keyID("kid").build(),claims);jwt.sign(new RSASSASigner((RSAPrivateKey)keys.getPrivate()));String token="Bearer "+jwt.serialize();
  try(var api=ApiLocalCatalog.iniciar(new ConsultaReservaOperacional(db),null,new ConsultaEstoque(db),0,auth)){
   var http=HttpClient.newHttpClient();String url="http://127.0.0.1:"+api.porta()+"/v1/estoque/"+id+"/disponibilidade";
   assertEquals(401,get(http,url+"?quantidade=1",null).statusCode());
   var response=get(http,url+"?quantidade="+disponivel,token);assertEquals(200,response.statusCode());var body=new ObjectMapper().readTree(response.body());assertEquals(disponivel,body.path("quantidadeDisponivel").asInt());assertTrue(body.path("disponivel").asBoolean());
   assertFalse(new ObjectMapper().readTree(get(http,url+"?quantidade="+(disponivel+1),token).body()).path("disponivel").asBoolean());
   assertEquals(400,get(http,url+"?quantidade=0",token).statusCode());assertEquals(400,get(http,url+"?quantidade=1&quantidade=1",token).statusCode());assertEquals(400,get(http,url,token).statusCode());
   assertEquals(404,get(http,"http://127.0.0.1:"+api.porta()+"/v1/estoque/9223372036854775807/disponibilidade?quantidade=1",token).statusCode());
  }
 }
 private static HttpResponse<String> get(HttpClient http,String url,String token)throws Exception{var req=HttpRequest.newBuilder(URI.create(url)).GET();if(token!=null)req.header("Authorization",token);return http.send(req.build(),HttpResponse.BodyHandlers.ofString());}
}
