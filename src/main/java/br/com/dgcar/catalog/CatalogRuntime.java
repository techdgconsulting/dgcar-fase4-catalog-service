package br.com.dgcar.catalog;

import br.com.dgcar.catalog.adapter.MigracoesCatalog;
import br.com.dgcar.catalog.adapter.ConsumidorReservaRabbit;
import br.com.dgcar.catalog.adapter.ConsumidorMovimentoRabbit;
import br.com.dgcar.catalog.adapter.PostgresMovimentoReservaRepository;
import br.com.dgcar.catalog.adapter.PostgresReservaRepository;
import br.com.dgcar.catalog.adapter.ProcessadorOutbox;
import br.com.dgcar.catalog.adapter.PublicadorOutboxRabbit;
import br.com.dgcar.catalog.adapter.TopologiaCatalog;
import br.com.dgcar.catalog.adapter.PrecosRabbit;
import br.com.dgcar.catalog.adapter.PublicadorReposicaoRabbit;
import com.rabbitmq.client.ConnectionFactory;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import javax.sql.DataSource;

/** Inicializa migrations, publicador e consumidores de comandos de estoque. */
public final class CatalogRuntime implements AutoCloseable {
    private final Thread publicadorWorker;
    private final Thread consumidorWorker;
    private final Thread movimentoWorker;
    private final Thread precosWorker, precosPublicadorWorker, reposicaoWorker;

    private CatalogRuntime(Thread publicadorWorker, Thread consumidorWorker, Thread movimentoWorker, Thread precosWorker, Thread precosPublicadorWorker,Thread reposicaoWorker) {
        this.publicadorWorker = publicadorWorker;
        this.consumidorWorker = consumidorWorker;
        this.movimentoWorker = movimentoWorker;
        this.precosWorker = precosWorker; this.precosPublicadorWorker = precosPublicadorWorker;this.reposicaoWorker=reposicaoWorker;
    }

    public static CatalogRuntime iniciar(DataSource banco, ConnectionFactory rabbit,
                                        long esperaVaziaMs, long atrasoInicialMs, long atrasoMaximoMs,
                                        long confirmacaoMs, Consumer<Exception> registrarFalha)
            throws IOException, TimeoutException {
        Objects.requireNonNull(banco); Objects.requireNonNull(rabbit);
        var publicador = new PublicadorOutboxRabbit(banco, rabbit, TopologiaCatalog.EXCHANGE,
                TopologiaCatalog.ROUTING_KEY, confirmacaoMs);
        var processador = new ProcessadorOutbox(publicador::publicarUm, registrarFalha,
                esperaVaziaMs, atrasoInicialMs, atrasoMaximoMs);
        var consumidor = new ConsumidorReservaRabbit(rabbit, new PostgresReservaRepository(banco), confirmacaoMs);
        var processadorComandos = new ProcessadorOutbox(consumidor::consumirUm, registrarFalha,
                esperaVaziaMs, atrasoInicialMs, atrasoMaximoMs);
        var consumidorMovimento = new ConsumidorMovimentoRabbit(rabbit, new PostgresMovimentoReservaRepository(banco), confirmacaoMs);
        var processadorMovimentos = new ProcessadorOutbox(consumidorMovimento::consumirUm, registrarFalha,
                esperaVaziaMs, atrasoInicialMs, atrasoMaximoMs);
        var precos = new PrecosRabbit(banco,rabbit,confirmacaoMs);
        var processadorPrecos = new ProcessadorOutbox(precos::consumirUm,registrarFalha,esperaVaziaMs,atrasoInicialMs,atrasoMaximoMs);
        var publicadorPrecos = new ProcessadorOutbox(precos::publicarUm,registrarFalha,esperaVaziaMs,atrasoInicialMs,atrasoMaximoMs);
        var reposicao=new PublicadorReposicaoRabbit(banco,rabbit,confirmacaoMs);
        var processadorReposicao=new ProcessadorOutbox(reposicao::publicarUm,registrarFalha,esperaVaziaMs,atrasoInicialMs,atrasoMaximoMs);
        MigracoesCatalog.aplicar(banco);
        try (var conexao = rabbit.newConnection(); var canal = conexao.createChannel()) {
            TopologiaCatalog.declararExchange(canal);
            TopologiaCatalog.declararComandos(canal);
            PrecosRabbit.declarar(canal);
        }
        Thread workerPublicador = new Thread(processador, "catalog-outbox");
        Thread workerConsumidor = new Thread(processadorComandos, "catalog-consumidor-reserva");
        Thread workerMovimento = new Thread(processadorMovimentos, "catalog-consumidor-movimento");
        Thread workerPrecos = new Thread(processadorPrecos,"catalog-consumidor-precos");
        Thread workerPublicadorPrecos = new Thread(publicadorPrecos,"catalog-outbox-precos");
        Thread workerReposicao = new Thread(processadorReposicao,"catalog-outbox-reposicao");
        workerPublicador.start();
        workerConsumidor.start();
        workerMovimento.start();
        workerPrecos.start();workerPublicadorPrecos.start();workerReposicao.start();
        return new CatalogRuntime(workerPublicador, workerConsumidor, workerMovimento,workerPrecos,workerPublicadorPrecos,workerReposicao);
    }

    public boolean ativo() { return publicadorWorker.isAlive() && consumidorWorker.isAlive() && movimentoWorker.isAlive() && precosWorker.isAlive() && precosPublicadorWorker.isAlive() && reposicaoWorker.isAlive(); }

    @Override public void close() throws InterruptedException {
        publicadorWorker.interrupt();
        consumidorWorker.interrupt();
        movimentoWorker.interrupt();
        precosWorker.interrupt();precosPublicadorWorker.interrupt();reposicaoWorker.interrupt();
        publicadorWorker.join(10_000);
        consumidorWorker.join(10_000);
        movimentoWorker.join(10_000);
        precosWorker.join(10_000);precosPublicadorWorker.join(10_000);reposicaoWorker.join(10_000);
        if (publicadorWorker.isAlive() || consumidorWorker.isAlive() || movimentoWorker.isAlive() || precosWorker.isAlive() || precosPublicadorWorker.isAlive() || reposicaoWorker.isAlive())
            throw new IllegalStateException("Processadores não encerraram no prazo");
    }
}
