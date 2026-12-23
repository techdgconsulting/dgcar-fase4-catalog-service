package br.com.dgcar.catalog.adapter;

import br.com.dgcar.catalog.security.AutorizadorLocal;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.*;
import java.nio.file.Files;
import java.security.*;
import java.security.interfaces.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class AutorizacaoCatalogTest {
 @TempDir Path temp;
 @Test void validaAssinaturaValidadePerfilEConfiguracao()throws Exception{
  var g=KeyPairGenerator.getInstance("RSA");g.initialize(2048);var par=g.generateKeyPair();var outro=g.generateKeyPair();var pem=temp.resolve("public.pem");Files.writeString(pem,"-----BEGIN PUBLIC KEY-----\n"+Base64.getMimeEncoder(64,new byte[]{'\n'}).encodeToString(par.getPublic().getEncoded())+"\n-----END PUBLIC KEY-----\n");var auth=AutorizadorLocal.configurar(pem.toString(),"iss","aud","kid");var now=Instant.now();
  assertEquals(AutorizadorLocal.Resultado.AUTORIZADO,auth.autorizar(List.of(token(par,"ATENDENTE",now))));assertEquals(AutorizadorLocal.Resultado.AUTORIZADO,auth.autorizar(List.of(token(par,"GESTOR",now))));assertEquals(AutorizadorLocal.Resultado.PROIBIDO,auth.autorizar(List.of(token(par,"MECANICO",now))));assertEquals(AutorizadorLocal.Resultado.NAO_AUTENTICADO,auth.autorizar(List.of(token(par,"ATENDENTE",now.minusSeconds(600)))));assertEquals(AutorizadorLocal.Resultado.NAO_AUTENTICADO,auth.autorizar(List.of(token(outro,"ATENDENTE",now))));assertEquals(AutorizadorLocal.Resultado.NAO_AUTENTICADO,auth.autorizar(null));assertEquals(AutorizadorLocal.Resultado.NAO_AUTENTICADO,auth.autorizar(List.of("Bearer inválido")));assertThrows(IllegalArgumentException.class,()->new AutorizadorLocal((RSAPublicKey)par.getPublic(),"","aud","kid",Clock.systemUTC()));Files.writeString(pem,"chave inválida");assertThrows(IllegalArgumentException.class,()->AutorizadorLocal.configurar(pem.toString(),"iss","aud","kid"));
 }
 private static String token(KeyPair par,String perfil,Instant data)throws Exception{var claims=new JWTClaimsSet.Builder().issuer("iss").audience("aud").subject(UUID.randomUUID().toString()).jwtID(UUID.randomUUID().toString()).issueTime(Date.from(data)).notBeforeTime(Date.from(data)).expirationTime(Date.from(data.plusSeconds(300))).claim("perfil",perfil).build();var jwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt")).keyID("kid").build(),claims);jwt.sign(new RSASSASigner((RSAPrivateKey)par.getPrivate()));return "Bearer "+jwt.serialize();}
}
