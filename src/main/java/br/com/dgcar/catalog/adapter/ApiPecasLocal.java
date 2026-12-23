package br.com.dgcar.catalog.adapter;

import br.com.dgcar.catalog.security.AutorizadorLocal;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

final class ApiPecasLocal {
 private static final ObjectMapper JSON=new ObjectMapper().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
 private record NovaPeca(String nome,String descricao,Integer quantidadeEstoque,java.math.BigDecimal valorUnitario,Integer estoqueMinimo){}
 private ApiPecasLocal(){}
 static void tratar(HttpExchange e,CadastroPecas repo,AutorizadorLocal auth)throws IOException{
  try(e){var headers=e.getRequestHeaders().get("Authorization");String perfil=auth.perfil(headers);
   if(perfil==null){e.getResponseHeaders().set("WWW-Authenticate","Bearer");responder(e,401,"{}");return;}
   if(!"GESTOR".equals(perfil)){responder(e,403,"{}");return;}
   String caminho=e.getRequestURI().getRawPath();
   if("/v1/pecas".equals(caminho)){if("POST".equals(e.getRequestMethod()))criar(e,repo);else listar(e,repo);return;}
   if("/v1/pecas/estoque-baixo".equals(caminho)){estoqueBaixo(e,repo);return;}
   var operacao=java.util.regex.Pattern.compile("^/v1/pecas/([1-9][0-9]*)/(repor-estoque|baixar-estoque|disponibilidade)$").matcher(caminho);
   if(operacao.matches()){operacaoEstoque(e,repo,auth,operacao.group(1),operacao.group(2));return;}
   if(!caminho.matches("/v1/pecas/[1-9][0-9]*")){responder(e,404,"{}");return;}
   try{long id=Long.parseLong(caminho.substring("/v1/pecas/".length()));
    if("DELETE".equals(e.getRequestMethod())){String query=e.getRequestURI().getRawQuery();if(query==null){if(repo.excluir(id)){e.getResponseHeaders().set("Cache-Control","no-store");e.sendResponseHeaders(204,-1);}else responder(e,404,"{}");return;}if(!query.matches("versaoEsperada=[1-9][0-9]*"))throw new IllegalArgumentException();long esperada=Long.parseLong(query.substring("versaoEsperada=".length()));responder(e,200,JSON.createObjectNode().put("versao",repo.inativar(id,esperada)).toString());return;}
    if(e.getRequestURI().getRawQuery()!=null)throw new IllegalArgumentException();
    if("GET".equals(e.getRequestMethod())){var p=repo.consultar(id);if(p==null||!p.ativo()){responder(e,404,"{}");return;}responder(e,200,JSON.writeValueAsString(p));return;}
    if(!"PUT".equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow","GET, PUT, DELETE");responder(e,405,"{}");return;}
    String tipo=e.getRequestHeaders().getFirst("Content-Type");if(tipo==null||!tipo.split(";",2)[0].trim().equalsIgnoreCase("application/json")){responder(e,415,"{}");return;}
    byte[] corpo=e.getRequestBody().readNBytes(4097);if(corpo.length>4096){responder(e,413,"{}");return;}
    var dados=JSON.readValue(corpo,CadastroPecas.Dados.class);if(dados==null)throw new IllegalArgumentException();
    if(dados.versaoEsperada()==null){var atualizado=repo.atualizar(id,dados);if(atualizado==null){responder(e,404,"{}");return;}responder(e,200,JSON.writeValueAsString(atualizado));return;}
    long versao=repo.salvar(id,dados);responder(e,200,JSON.createObjectNode().put("versao",versao).toString());
   }catch(com.fasterxml.jackson.core.JacksonException|IllegalArgumentException ex){responder(e,400,"{}");}catch(IllegalStateException ex){responder(e,409,"{}");}catch(SQLException ex){responder(e,"23505".equals(ex.getSQLState())?409:503,"{}");}
  }
 }
 private static void operacaoEstoque(HttpExchange e,CadastroPecas repo,AutorizadorLocal auth,String idTexto,String operacao)throws IOException{
  boolean consulta="disponibilidade".equals(operacao);String metodo=consulta?"GET":"PATCH";
  if(!metodo.equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow",metodo);responder(e,405,"{}");return;}
  try{String query=e.getRequestURI().getRawQuery();if(query==null||!query.matches("quantidade=[1-9][0-9]*"))throw new IllegalArgumentException();
   int quantidade=Integer.parseInt(query.substring("quantidade=".length()));long id=Long.parseLong(idTexto);
   if(consulta){var saldo=repo.disponibilidade(id);if(saldo.isEmpty()){responder(e,404,"{}");return;}int disponivel=saldo.get().quantidadeDisponivel();responder(e,200,JSON.createObjectNode().put("pecaId",id).put("quantidadeSolicitada",quantidade).put("quantidadeDisponivel",disponivel).put("disponivel",disponivel>=quantidade).toString());return;}
   var resultado=repo.movimentar(id,quantidade,"repor-estoque".equals(operacao),auth.operadorId(e.getRequestHeaders().get("Authorization")));if(resultado==null){responder(e,404,"{}");return;}responder(e,200,JSON.writeValueAsString(resultado));
  }catch(IllegalArgumentException ex){responder(e,400,"{}");}catch(IllegalStateException ex){responder(e,409,"{}");}catch(SQLException ex){responder(e,"22003".equals(ex.getSQLState())?409:503,"{}");}
 }
 private static void estoqueBaixo(HttpExchange e,CadastroPecas repo)throws IOException{
  if(!"GET".equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow","GET");responder(e,405,"{}");return;}
  if(e.getRequestURI().getRawQuery()!=null){responder(e,400,"{}");return;}
  try{responder(e,200,JSON.writeValueAsString(repo.listarEstoqueBaixo()));}catch(SQLException ex){responder(e,503,"{}");}
 }
 private static void criar(HttpExchange e,CadastroPecas repo)throws IOException{
  if(e.getRequestURI().getRawQuery()!=null){responder(e,400,"{}");return;}String tipo=e.getRequestHeaders().getFirst("Content-Type");if(tipo==null||!tipo.split(";",2)[0].trim().equalsIgnoreCase("application/json")){responder(e,415,"{}");return;}
  byte[] corpo=e.getRequestBody().readNBytes(4097);if(corpo.length>4096){responder(e,413,"{}");return;}
  try{var dados=JSON.readValue(corpo,NovaPeca.class);if(dados==null)throw new IllegalArgumentException();var criada=repo.criar(dados.nome(),dados.descricao(),dados.valorUnitario(),dados.quantidadeEstoque(),dados.estoqueMinimo());responder(e,201,JSON.writeValueAsString(criada));}
  catch(com.fasterxml.jackson.core.JacksonException|IllegalArgumentException ex){responder(e,400,"{}");}catch(IllegalStateException ex){responder(e,409,"{}");}catch(SQLException ex){responder(e,503,"{}");}
 }
 private static void listar(HttpExchange e,CadastroPecas repo)throws IOException{
  if(!"GET".equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow","GET");responder(e,405,"{}");return;}
  try{long apos=0;int limite=50;var vistos=new java.util.HashSet<String>();String query=e.getRequestURI().getRawQuery();
   if(query==null){responder(e,200,JSON.writeValueAsString(repo.listarTodos()));return;}
   if(query!=null)for(String parte:query.split("&",-1)){String[] p=parte.split("=",-1);if(p.length!=2||!vistos.add(p[0])||!p[1].matches("0|[1-9][0-9]*"))throw new IllegalArgumentException();if("aposId".equals(p[0]))apos=Long.parseLong(p[1]);else if("limite".equals(p[0]))limite=Integer.parseInt(p[1]);else throw new IllegalArgumentException();}
   responder(e,200,JSON.writeValueAsString(repo.listar(apos,limite)));
  }catch(IllegalArgumentException ex){responder(e,400,"{}");}catch(SQLException ex){responder(e,503,"{}");}
 }
 private static void responder(HttpExchange e,int codigo,String corpo)throws IOException{byte[] bytes=corpo.getBytes(StandardCharsets.UTF_8);e.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");e.getResponseHeaders().set("Cache-Control","no-store");e.sendResponseHeaders(codigo,bytes.length);try(var out=e.getResponseBody()){out.write(bytes);}}
}
