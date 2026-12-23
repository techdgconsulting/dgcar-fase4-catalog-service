package br.com.dgcar.catalog.adapter;

import br.com.dgcar.catalog.security.AutorizadorLocal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

final class ApiEstoqueLocal {
 private static final ObjectMapper JSON=new ObjectMapper().enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).disable(com.fasterxml.jackson.databind.DeserializationFeature.ACCEPT_FLOAT_AS_INT).disable(com.fasterxml.jackson.databind.MapperFeature.ALLOW_COERCION_OF_SCALARS).enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
 private record Pedido(String operacaoId,Integer quantidade) {}
 private record Minimo(Integer estoqueMinimo) {}
 private record Baixa(String operacaoId,Integer quantidade,String motivo) {}
 private ApiEstoqueLocal() {}
 static void tratar(HttpExchange e,ConsultaEstoque repo,AutorizadorLocal auth)throws IOException{
  try(e){
   var acesso=auth.autorizar(e.getRequestHeaders().get("Authorization"));
   boolean leituraMecanico=acesso==AutorizadorLocal.Resultado.PROIBIDO&&"MECANICO".equals(auth.perfil(e.getRequestHeaders().get("Authorization")))&&"GET".equals(e.getRequestMethod())&&e.getRequestURI().getRawPath().matches("/v1/estoque/[1-9][0-9]*");
   if(acesso!=AutorizadorLocal.Resultado.AUTORIZADO&&!leituraMecanico){if(acesso==AutorizadorLocal.Resultado.NAO_AUTENTICADO)e.getResponseHeaders().set("WWW-Authenticate","Bearer");responder(e,acesso==AutorizadorLocal.Resultado.NAO_AUTENTICADO?401:403,"{}");return;}
   String caminho=e.getRequestURI().getRawPath();
   if(caminho.equals("/v1/estoque/baixo")){baixo(e,repo,auth);return;}
   if(caminho.matches("/v1/estoque/[1-9][0-9]*/minimo")){minimo(e,repo,auth,caminho);return;}
   if(caminho.matches("/v1/estoque/[1-9][0-9]*/baixas")){baixar(e,repo,auth,caminho);return;}
   if(caminho.matches("/v1/estoque/[1-9][0-9]*/reposicoes")&&e.getRequestURI().getRawQuery()==null){if(!"GESTOR".equals(auth.perfil(e.getRequestHeaders().get("Authorization")))){responder(e,403,"{}");return;}repor(e,repo,caminho);return;}
   if(caminho.matches("/v1/estoque/[1-9][0-9]*/disponibilidade")){if(!"GESTOR".equals(auth.perfil(e.getRequestHeaders().get("Authorization")))){responder(e,403,"{}");return;}disponibilidade(e,repo,caminho);return;}
   if(!caminho.matches("/v1/estoque/[1-9][0-9]*")||e.getRequestURI().getRawQuery()!=null){responder(e,404,"{}");return;}
   if(!"GET".equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow","GET");responder(e,405,"{}");return;}
   try{long id=Long.parseLong(caminho.substring("/v1/estoque/".length()));var saldo=repo.consultar(id);if(saldo.isEmpty()){responder(e,404,"{}");return;}responder(e,200,JSON.writeValueAsString(saldo.get()));}
   catch(IllegalArgumentException ex){responder(e,400,"{}");}catch(SQLException ex){responder(e,503,"{}");}
  }
 }
 private static void baixar(HttpExchange e,ConsultaEstoque repo,AutorizadorLocal auth,String caminho)throws IOException{
  var headers=e.getRequestHeaders().get("Authorization");if(!"GESTOR".equals(auth.perfil(headers))){responder(e,403,"{}");return;}
  if(e.getRequestURI().getRawQuery()!=null){responder(e,400,"{}");return;}
  if(!"POST".equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow","POST");responder(e,405,"{}");return;}
  String tipo=e.getRequestHeaders().getFirst("Content-Type");if(tipo==null||!tipo.split(";",2)[0].trim().equalsIgnoreCase("application/json")){responder(e,415,"{}");return;}
  byte[] bytes=e.getRequestBody().readNBytes(4097);if(bytes.length>4096){responder(e,413,"{}");return;}
  try{long id=Long.parseLong(caminho.substring("/v1/estoque/".length(),caminho.length()-"/baixas".length()));var dados=JSON.readValue(bytes,Baixa.class);
   if(dados==null||dados.operacaoId()==null||dados.quantidade()==null)throw new IllegalArgumentException();var operacao=java.util.UUID.fromString(dados.operacaoId());if(!operacao.toString().equals(dados.operacaoId()))throw new IllegalArgumentException();
   responder(e,200,JSON.writeValueAsString(repo.baixar(id,operacao,dados.quantidade(),auth.operadorId(headers),dados.motivo())));
  }catch(com.fasterxml.jackson.core.JacksonException|IllegalArgumentException ex){responder(e,400,"{}");}catch(java.util.NoSuchElementException ex){responder(e,404,"{}");}catch(IllegalStateException ex){responder(e,409,"{}");}catch(SQLException ex){responder(e,503,"{}");}
 }
 private static void baixo(HttpExchange e,ConsultaEstoque repo,AutorizadorLocal auth)throws IOException{
  if(!"GESTOR".equals(auth.perfil(e.getRequestHeaders().get("Authorization")))){responder(e,403,"{}");return;}
  if(!"GET".equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow","GET");responder(e,405,"{}");return;}
  try{long apos=0;int limite=50;var vistos=new java.util.HashSet<String>();String query=e.getRequestURI().getRawQuery();
   if(query!=null)for(String parte:query.split("&",-1)){String[] p=parte.split("=",-1);if(p.length!=2||!vistos.add(p[0])||!p[1].matches("0|[1-9][0-9]*"))throw new IllegalArgumentException();
    if("aposId".equals(p[0]))apos=Long.parseLong(p[1]);else if("limite".equals(p[0]))limite=Integer.parseInt(p[1]);else throw new IllegalArgumentException();}
   responder(e,200,JSON.writeValueAsString(repo.listarBaixo(apos,limite)));
  }catch(IllegalArgumentException ex){responder(e,400,"{}");}catch(SQLException ex){responder(e,503,"{}");}
 }
 private static void minimo(HttpExchange e,ConsultaEstoque repo,AutorizadorLocal auth,String caminho)throws IOException{
  if(!"GESTOR".equals(auth.perfil(e.getRequestHeaders().get("Authorization")))){responder(e,403,"{}");return;}
  if(e.getRequestURI().getRawQuery()!=null){responder(e,400,"{}");return;}
  if(!"PUT".equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow","PUT");responder(e,405,"{}");return;}
  String tipo=e.getRequestHeaders().getFirst("Content-Type");if(tipo==null||!tipo.split(";",2)[0].trim().equalsIgnoreCase("application/json")){responder(e,415,"{}");return;}
  byte[] bytes=e.getRequestBody().readNBytes(4097);if(bytes.length>4096){responder(e,413,"{}");return;}
  try{long id=Long.parseLong(caminho.substring("/v1/estoque/".length(),caminho.length()-"/minimo".length()));var dados=JSON.readValue(bytes,Minimo.class);
   if(dados==null||dados.estoqueMinimo()==null)throw new IllegalArgumentException();if(!repo.definirMinimo(id,dados.estoqueMinimo())){responder(e,404,"{}");return;}
   responder(e,200,JSON.writeValueAsString(dados));
  }catch(com.fasterxml.jackson.core.JacksonException|IllegalArgumentException ex){responder(e,400,"{}");}catch(IllegalStateException ex){responder(e,409,"{}");}catch(SQLException ex){responder(e,503,"{}");}
 }
 private static void disponibilidade(HttpExchange e,ConsultaEstoque repo,String caminho)throws IOException{
  if(!"GET".equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow","GET");responder(e,405,"{}");return;}
  try{
   String query=e.getRequestURI().getRawQuery();if(query==null||!query.matches("quantidade=[1-9][0-9]*"))throw new IllegalArgumentException();
   int quantidade=Integer.parseInt(query.substring("quantidade=".length()));long id=Long.parseLong(caminho.substring("/v1/estoque/".length(),caminho.length()-"/disponibilidade".length()));
   var saldo=repo.consultar(id);if(saldo.isEmpty()){responder(e,404,"{}");return;}
   var out=JSON.createObjectNode().put("pecaId",id).put("quantidadeSolicitada",quantidade).put("quantidadeDisponivel",saldo.get().quantidadeDisponivel()).put("disponivel",saldo.get().quantidadeDisponivel()>=quantidade);
   responder(e,200,out.toString());
  }catch(IllegalArgumentException ex){responder(e,400,"{}");}catch(SQLException ex){responder(e,503,"{}");}
 }
 private static void repor(HttpExchange e,ConsultaEstoque repo,String caminho)throws IOException{
  if(!"POST".equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow","POST");responder(e,405,"{}");return;}
  String tipo=e.getRequestHeaders().getFirst("Content-Type");if(tipo==null||!tipo.split(";",2)[0].trim().equalsIgnoreCase("application/json")){responder(e,415,"{}");return;}
  byte[] corpo=e.getRequestBody().readNBytes(4097);if(corpo.length>4096){responder(e,413,"{}");return;}
  try{
   long id=Long.parseLong(caminho.substring("/v1/estoque/".length(),caminho.length()-"/reposicoes".length()));
   Pedido pedido=JSON.readValue(corpo,Pedido.class);if(pedido==null||pedido.operacaoId()==null||pedido.quantidade()==null)throw new IllegalArgumentException();
   var op=java.util.UUID.fromString(pedido.operacaoId());if(!op.toString().equals(pedido.operacaoId()))throw new IllegalArgumentException();
   responder(e,200,JSON.writeValueAsString(repo.repor(id,op,pedido.quantidade())));
  }catch(com.fasterxml.jackson.core.JacksonException|IllegalArgumentException ex){responder(e,400,"{}");}
  catch(java.util.NoSuchElementException ex){responder(e,404,"{}");}catch(IllegalStateException ex){responder(e,409,"{}");}
  catch(SQLException ex){responder(e,"22003".equals(ex.getSQLState())?409:503,"{}");}
 }
 private static void responder(HttpExchange e,int status,String json)throws IOException{byte[] b=json.getBytes(StandardCharsets.UTF_8);e.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");e.getResponseHeaders().set("Cache-Control","no-store");e.sendResponseHeaders(status,b.length);try(var out=e.getResponseBody()){out.write(b);}}
}
