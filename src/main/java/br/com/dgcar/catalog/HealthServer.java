package br.com.dgcar.catalog;

import com.rabbitmq.client.ConnectionFactory;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;

/** Endpoints operacionais sem dados de negócio ou credenciais. */
public final class HealthServer implements AutoCloseable {
    @FunctionalInterface interface Verificacao { boolean verificar() throws Exception; }
    private final HttpServer servidor;
    private final ExecutorService executor;

    private HealthServer(HttpServer servidor, ExecutorService executor) { this.servidor = servidor; this.executor = executor; }

    public static HealthServer iniciar(int porta, BooleanSupplier workers, DataSource banco, ConnectionFactory rabbit) throws IOException {
        Objects.requireNonNull(banco); Objects.requireNonNull(rabbit);
        return iniciar(porta, workers, () -> {
            try (var conexao = banco.getConnection()) { return conexao.isValid(2); }
        }, () -> {
            try (var conexao = rabbit.newConnection(); var canal = conexao.createChannel()) {
                canal.exchangeDeclarePassive("dgcar.comandos.v1");
                canal.exchangeDeclarePassive("dgcar.eventos.v1");
                for (String fila : java.util.List.of("catalog.reserva.comandos.v2", "catalog.reserva.falhas.v2",
                        "catalog.movimentos.comandos.v2", "catalog.movimentos.falhas.v2",
                        "catalog.precos.comandos.v2", "catalog.precos.falhas.v2")) canal.queueDeclarePassive(fila);
                return true;
            }
        });
    }

    static HealthServer iniciar(int porta, BooleanSupplier workers, Verificacao banco, Verificacao rabbit) throws IOException {
        Objects.requireNonNull(workers); Objects.requireNonNull(banco); Objects.requireNonNull(rabbit);
        if (porta < 0 || porta > 65535) throw new IllegalArgumentException("Porta inválida");
        var servidor = HttpServer.create(new InetSocketAddress("0.0.0.0", porta), 8);
        var executor = Executors.newFixedThreadPool(4);
        servidor.setExecutor(executor);
        servidor.createContext("/live", ex -> responder(ex, "/live", () -> workers.getAsBoolean()));
        servidor.createContext("/ready", ex -> responder(ex, "/ready", () -> workers.getAsBoolean() && banco.verificar() && rabbit.verificar()));
        servidor.start();
        return new HealthServer(servidor, executor);
    }

    int porta() { return servidor.getAddress().getPort(); }

    private static void responder(HttpExchange ex, String caminho, Verificacao verificacao) throws IOException {
        try (ex) {
            if (!caminho.equals(ex.getRequestURI().getPath())) { ex.sendResponseHeaders(404, -1); return; }
            if (!"GET".equals(ex.getRequestMethod())) { ex.sendResponseHeaders(405, -1); return; }
            boolean ok;
            try { ok = verificacao.verificar(); } catch (Exception e) { ok = false; }
            byte[] corpo = (ok ? "ok\n" : "indisponivel\n").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
            ex.sendResponseHeaders(ok ? 200 : 503, corpo.length);
            ex.getResponseBody().write(corpo);
        }
    }

    @Override public void close() { servidor.stop(0); executor.shutdownNow(); }
}
