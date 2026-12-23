package br.com.dgcar.catalog.adapter;

import br.com.dgcar.catalog.security.AutorizadorLocal;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Consulta experimental em loopback para operadores autenticados. */
public final class ApiLocalCatalog implements AutoCloseable {
 private final HttpServer server;private final ExecutorService pool;
 private ApiLocalCatalog(HttpServer server,ExecutorService pool){this.server=server;this.pool=pool;}
 public static ApiLocalCatalog iniciar(ConsultaReservaOperacional repo,int porta,AutorizadorLocal auth)throws IOException{
  return iniciar(repo,null,porta,auth);
 }
 public static ApiLocalCatalog iniciar(ConsultaReservaOperacional repo,PostgresPrecosRepository precos,int porta,AutorizadorLocal auth)throws IOException{
  return iniciar(repo,precos,null,porta,auth);
 }
 public static ApiLocalCatalog iniciar(ConsultaReservaOperacional repo,PostgresPrecosRepository precos,ConsultaEstoque estoque,int porta,AutorizadorLocal auth)throws IOException{
  return iniciar(repo,precos,estoque,porta,auth,"127.0.0.1");
 }
 public static ApiLocalCatalog iniciar(ConsultaReservaOperacional repo,PostgresPrecosRepository precos,ConsultaEstoque estoque,int porta,AutorizadorLocal auth,String bind)throws IOException{
  java.util.Objects.requireNonNull(repo);java.util.Objects.requireNonNull(auth);if(porta<0||porta>65535)throw new IllegalArgumentException("Porta inválida");if(!"127.0.0.1".equals(bind)&&!"0.0.0.0".equals(bind))throw new IllegalArgumentException("Endereço de escuta inválido");var server=HttpServer.create(new InetSocketAddress(InetAddress.getByName(bind),porta),32);var pool=Executors.newFixedThreadPool(4);server.setExecutor(pool);server.createContext("/v1/reservas/",e->consultar(e,repo,auth));if(precos!=null)server.createContext("/v1/itens/",e->CadastroPrecosLocal.tratar(e,precos,auth));if(estoque!=null){server.createContext("/v1/estoque/",e->ApiEstoqueLocal.tratar(e,estoque,auth));server.createContext("/v1/pecas",e->ApiPecasLocal.tratar(e,estoque.cadastroPecas(),auth));server.createContext("/v1/servicos",e->ApiServicosLocal.tratar(e,estoque.cadastroServicos(),auth));}server.start();return new ApiLocalCatalog(server,pool);
 }
 public int porta(){return server.getAddress().getPort();}public void close(){server.stop(0);pool.shutdownNow();}
 private static void consultar(HttpExchange e,ConsultaReservaOperacional repo,AutorizadorLocal auth)throws IOException{
  try(e){String path=e.getRequestURI().getRawPath(),prefix="/v1/reservas/";if(e.getRequestURI().getRawQuery()!=null||!path.startsWith(prefix)){responder(e,404,"{}");return;}if(!"GET".equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow","GET");responder(e,405,"{}");return;}var acesso=auth.autorizar(e.getRequestHeaders().get("Authorization"));if(acesso!=AutorizadorLocal.Resultado.AUTORIZADO){if(acesso==AutorizadorLocal.Resultado.NAO_AUTENTICADO)e.getResponseHeaders().set("WWW-Authenticate","Bearer");responder(e,acesso==AutorizadorLocal.Resultado.NAO_AUTENTICADO?401:403,"{}");return;}
   try{String id=path.substring(prefix.length());UUID reserva=UUID.fromString(id);if(!reserva.toString().equals(id))throw new IllegalArgumentException();String resultado=repo.consultar(reserva);responder(e,resultado==null?404:200,resultado==null?"{}":resultado);}catch(IllegalArgumentException ex){responder(e,400,"{}");}catch(SQLException ex){responder(e,503,"{}");}
  }
 }
 private static void responder(HttpExchange e,int status,String json)throws IOException{byte[] b=json.getBytes(StandardCharsets.UTF_8);e.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");e.getResponseHeaders().set("Cache-Control","no-store");e.sendResponseHeaders(status,b.length);try(var out=e.getResponseBody()){out.write(b);}}
}
