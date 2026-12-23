package br.com.dgcar.catalog.adapter;

import br.com.dgcar.catalog.security.AutorizadorLocal;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

/** Consulta e escrita operacional local de preços, sem movimentação de estoque. */
final class CadastroPrecosLocal {
 private static final ObjectMapper JSON=new ObjectMapper().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
 private record Dados(String descricao,BigDecimal preco,Boolean ativo,Long versaoEsperada) {}
 private CadastroPrecosLocal() {}
 static void tratar(HttpExchange e,PostgresPrecosRepository repo,AutorizadorLocal auth)throws IOException{
  try(e){
   var acesso=auth.autorizar(e.getRequestHeaders().get("Authorization"));
   boolean leituraMecanico=acesso==AutorizadorLocal.Resultado.PROIBIDO&&"MECANICO".equals(auth.perfil(e.getRequestHeaders().get("Authorization")))&&"GET".equals(e.getRequestMethod())&&e.getRequestURI().getRawPath().matches("/v1/itens/(PECA|SERVICO)/[1-9][0-9]*");
   if(acesso!=AutorizadorLocal.Resultado.AUTORIZADO&&!leituraMecanico){if(acesso==AutorizadorLocal.Resultado.NAO_AUTENTICADO)e.getResponseHeaders().set("WWW-Authenticate","Bearer");responder(e,acesso==AutorizadorLocal.Resultado.NAO_AUTENTICADO?401:403,"{}");return;}
   String path=e.getRequestURI().getRawPath();
   if(path.matches("/v1/itens/(PECA|SERVICO)")){
    if(!"GET".equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow","GET");responder(e,405,"{}");return;}
    listar(e,repo,path);return;
   }
   if(!path.matches("/v1/itens/(PECA|SERVICO)/[1-9][0-9]*")||e.getRequestURI().getRawQuery()!=null){responder(e,404,"{}");return;}
   if("GET".equals(e.getRequestMethod())){consultar(e,repo,path);return;}
   if(!"PUT".equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow","GET, PUT");responder(e,405,"{}");return;}
   String tipo=e.getRequestHeaders().getFirst("Content-Type");if(tipo==null||!tipo.split(";",2)[0].trim().equalsIgnoreCase("application/json")){responder(e,415,"{}");return;}
   byte[] corpo=e.getRequestBody().readNBytes(4097);if(corpo.length>4096){responder(e,413,"{}");return;}
   try{
    String[] partes=path.split("/");long id=Long.parseLong(partes[4]);var dados=JSON.readValue(corpo,Dados.class);
    if(dados==null||dados.preco()==null||dados.ativo()==null||dados.versaoEsperada()==null)throw new IllegalArgumentException();
    long versao=repo.registrar(PostgresPrecosRepository.Tipo.valueOf(partes[3]),id,dados.versaoEsperada(),dados.descricao(),dados.preco(),dados.ativo());
    responder(e,200,"{\"versao\":"+versao+"}");
   }catch(com.fasterxml.jackson.core.JacksonException|IllegalArgumentException ex){responder(e,400,"{}");}
   catch(IllegalStateException ex){responder(e,409,"{}");}catch(SQLException ex){responder(e,503,"{}");}
  }
 }
 private static void listar(HttpExchange e,PostgresPrecosRepository repo,String path)throws IOException{
  try{
   long aposId=0;int limite=50;boolean viuId=false,viuLimite=false;String query=e.getRequestURI().getRawQuery();
   if(query!=null)for(String parametro:query.split("&",-1)){
    String[] par=parametro.split("=",-1);if(par.length!=2||!par[1].matches("0|[1-9][0-9]*"))throw new IllegalArgumentException();
    if(par[0].equals("aposId")&&!viuId){aposId=Long.parseLong(par[1]);viuId=true;}
    else if(par[0].equals("limite")&&!viuLimite){limite=Integer.parseInt(par[1]);viuLimite=true;}
    else throw new IllegalArgumentException();
   }
   var tipo=PostgresPrecosRepository.Tipo.valueOf(path.substring("/v1/itens/".length()));
   responder(e,200,JSON.writeValueAsString(repo.listarAtuais(tipo,aposId,limite)));
  }catch(IllegalArgumentException ex){responder(e,400,"{}");}catch(SQLException ex){responder(e,503,"{}");}
 }
 private static void consultar(HttpExchange e,PostgresPrecosRepository repo,String path)throws IOException{
  try{String[] partes=path.split("/");var item=repo.consultarAtual(PostgresPrecosRepository.Tipo.valueOf(partes[3]),Long.parseLong(partes[4]));
   if(item.isEmpty()){responder(e,404,"{}");return;}responder(e,200,JSON.writeValueAsString(item.get()));
  }catch(IllegalArgumentException ex){responder(e,400,"{}");}catch(SQLException ex){responder(e,503,"{}");}
 }
 private static void responder(HttpExchange e,int status,String json)throws IOException{byte[] b=json.getBytes(StandardCharsets.UTF_8);e.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");e.getResponseHeaders().set("Cache-Control","no-store");e.sendResponseHeaders(status,b.length);try(var out=e.getResponseBody()){out.write(b);}}
}
