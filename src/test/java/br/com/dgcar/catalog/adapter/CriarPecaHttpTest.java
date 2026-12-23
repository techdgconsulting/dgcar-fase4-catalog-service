package br.com.dgcar.catalog.adapter;

import static org.junit.jupiter.api.Assertions.*;
import br.com.dgcar.catalog.security.AutorizadorLocal;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

class CriarPecaHttpTest {
 @Test void validaCadastroAntesDeConsultarBanco()throws Exception{
  var db=new PGSimpleDataSource(){@Override public java.sql.Connection getConnection()throws SQLException{throw new SQLException("Banco indisponível");}};
  var g=KeyPairGenerator.getInstance("RSA");g.initialize(2048);var par=g.generateKeyPair();var auth=new AutorizadorLocal((RSAPublicKey)par.getPublic(),"iss","aud","kid",Clock.systemUTC());
  var agora=Instant.now();var claims=new JWTClaimsSet.Builder().issuer("iss").audience("aud").subject(UUID.randomUUID().toString()).jwtID(UUID.randomUUID().toString()).issueTime(Date.from(agora)).notBeforeTime(Date.from(agora)).expirationTime(Date.from(agora.plusSeconds(300))).claim("perfil","GESTOR").build();
  var jwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt")).keyID("kid").build(),claims);jwt.sign(new RSASSASigner(par.getPrivate()));String token="Bearer "+jwt.serialize();
  var atendenteJwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt")).keyID("kid").build(),new JWTClaimsSet.Builder(claims).claim("perfil","ATENDENTE").build());atendenteJwt.sign(new RSASSASigner(par.getPrivate()));String atendente="Bearer "+atendenteJwt.serialize();
  try(var api=ApiLocalCatalog.iniciar(new ConsultaReservaOperacional(db),new PostgresPrecosRepository(db),new ConsultaEstoque(db),0,auth,"127.0.0.1")){
   String url="http://127.0.0.1:"+api.porta()+"/v1/pecas";var http=HttpClient.newHttpClient();
   assertEquals(401,enviar(http,url,null,"{}"));assertEquals(400,enviar(http,url,token,"{}"));assertEquals(400,enviar(http,url,token,"{\"nome\":\"Filtro\",\"quantidadeEstoque\":-1,\"valorUnitario\":10}"));assertEquals(503,enviar(http,url,token,"{\"nome\":\"Filtro\",\"quantidadeEstoque\":2,\"valorUnitario\":10}"));
   assertEquals(503,enviar(http,url,token,"{\"nome\":\"Filtro\",\"quantidadeEstoque\":2,\"valorUnitario\":10.125}"));assertEquals(400,enviar(http,url,token,"{\"nome\":\"Filtro\",\"quantidadeEstoque\":2,\"valorUnitario\":0.009}"));
   String servicos="http://127.0.0.1:"+api.porta()+"/v1/servicos";
   assertEquals(403,consultar(http,url,atendente));assertEquals(503,consultar(http,url,token));assertEquals(503,consultar(http,url+"?limite=2",token));
   assertEquals(401,consultar(http,url+"/estoque-baixo",null));assertEquals(403,consultar(http,url+"/estoque-baixo",atendente));assertEquals(503,consultar(http,url+"/estoque-baixo",token));assertEquals(400,consultar(http,url+"/estoque-baixo?limite=1",token));assertEquals(405,enviar(http,url+"/estoque-baixo",token,"{}"));
   assertEquals(403,consultar(http,servicos,atendente));assertEquals(503,consultar(http,servicos,token));assertEquals(503,consultar(http,servicos+"?limite=2",token));
   assertEquals(401,enviar(http,servicos,null,"{}"));assertEquals(400,enviar(http,servicos,token,"{}"));
   assertEquals(400,enviar(http,servicos,token,"{\"nome\":\"Revisão\",\"valorUnitario\":10,\"tempoEstimadoMinutos\":0}"));
   assertEquals(400,enviar(http,servicos,token,"{\"nome\":\"<script>x</script>\",\"valorUnitario\":10}"));
   assertEquals(503,enviar(http,servicos,token,"{\"nome\":\"Revisão\",\"valorUnitario\":10,\"tempoEstimadoMinutos\":60}"));
   assertEquals(503,enviar(http,servicos,token,"{\"nome\":\"Revisão\",\"valorUnitario\":10.125}"));assertEquals(400,enviar(http,servicos,token,"{\"nome\":\"Revisão\",\"valorUnitario\":1000000}"));
   String alterarServico="{\"nome\":\"Revisão\",\"descricao\":\"Completa\",\"valorUnitario\":10,\"tempoEstimadoMinutos\":60}";
   assertEquals(403,atualizar(http,servicos+"/1",atendente,alterarServico));assertEquals(503,atualizar(http,servicos+"/1",token,alterarServico));assertEquals(400,atualizar(http,servicos+"/1",token,alterarServico.replace("\"tempoEstimadoMinutos\":60","\"tempoEstimadoMinutos\":0")));
   String alterar="{\"nome\":\"Filtro\",\"valorUnitario\":10,\"estoqueMinimo\":5,\"versaoEsperada\":1,\"quantidadeEstoque\":-1}";
   assertEquals(400,atualizar(http,url+"/1",token,alterar));assertEquals(503,atualizar(http,url+"/1",token,alterar.replace("-1","3")));
   String semVersao="{\"nome\":\"Filtro\",\"valorUnitario\":10,\"quantidadeEstoque\":3}";
   assertEquals(403,atualizar(http,url+"/1",atendente,semVersao));assertEquals(503,atualizar(http,url+"/1",token,semVersao));assertEquals(400,atualizar(http,url+"/1",token,"{\"nome\":\"Filtro\",\"valorUnitario\":10}"));assertEquals(400,atualizar(http,url+"/1",token,semVersao.replace("\"quantidadeEstoque\":3","\"quantidadeEstoque\":-1")));
   assertEquals(401,excluir(http,url+"/1",null));assertEquals(503,excluir(http,url+"/1",token));assertEquals(503,excluir(http,servicos+"/1",token));assertEquals(400,excluir(http,servicos+"/1?versaoEsperada=0",token));
   String estoque="http://127.0.0.1:"+api.porta()+"/v1/estoque/1";
   assertEquals(401,consultar(http,estoque+"/disponibilidade?quantidade=1",null));assertEquals(403,consultar(http,estoque+"/disponibilidade?quantidade=1",atendente));
   assertEquals(503,consultar(http,estoque+"/disponibilidade?quantidade=1",token));
   assertEquals(401,enviar(http,estoque+"/reposicoes",null,"{}"));assertEquals(403,enviar(http,estoque+"/reposicoes",atendente,"{}"));
   assertEquals(503,enviar(http,estoque+"/reposicoes",token,"{\"operacaoId\":\""+UUID.randomUUID()+"\",\"quantidade\":1}"));
   assertEquals(503,enviar(http,estoque+"/baixas",token,"{\"operacaoId\":\""+UUID.randomUUID()+"\",\"quantidade\":1,\"motivo\":\"Teste\"}"));
   for(String rota:java.util.List.of("/repor-estoque","/baixar-estoque")){
    assertEquals(401,alterarEstoque(http,url+"/1"+rota+"?quantidade=1",null));assertEquals(403,alterarEstoque(http,url+"/1"+rota+"?quantidade=1",atendente));
    assertEquals(400,alterarEstoque(http,url+"/1"+rota+"?quantidade=0",token));assertEquals(503,alterarEstoque(http,url+"/1"+rota+"?quantidade=1",token));
    assertEquals(405,consultar(http,url+"/1"+rota+"?quantidade=1",token));
   }
   assertEquals(403,consultar(http,url+"/1/disponibilidade?quantidade=1",atendente));assertEquals(503,consultar(http,url+"/1/disponibilidade?quantidade=1",token));
  }
 }
 private static int enviar(HttpClient http,String url,String token,String corpo)throws Exception{var req=HttpRequest.newBuilder(URI.create(url)).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(corpo));if(token!=null)req.header("Authorization",token);return http.send(req.build(),HttpResponse.BodyHandlers.discarding()).statusCode();}
 private static int atualizar(HttpClient http,String url,String token,String corpo)throws Exception{return http.send(HttpRequest.newBuilder(URI.create(url)).header("Authorization",token).header("Content-Type","application/json").PUT(HttpRequest.BodyPublishers.ofString(corpo)).build(),HttpResponse.BodyHandlers.discarding()).statusCode();}
 private static int excluir(HttpClient http,String url,String token)throws Exception{var req=HttpRequest.newBuilder(URI.create(url));if(token!=null)req.header("Authorization",token);return http.send(req.DELETE().build(),HttpResponse.BodyHandlers.discarding()).statusCode();}
 private static int consultar(HttpClient http,String url,String token)throws Exception{var req=HttpRequest.newBuilder(URI.create(url));if(token!=null)req.header("Authorization",token);return http.send(req.GET().build(),HttpResponse.BodyHandlers.discarding()).statusCode();}
 private static int alterarEstoque(HttpClient http,String url,String token)throws Exception{var req=HttpRequest.newBuilder(URI.create(url));if(token!=null)req.header("Authorization",token);return http.send(req.method("PATCH",HttpRequest.BodyPublishers.noBody()).build(),HttpResponse.BodyHandlers.discarding()).statusCode();}
}
