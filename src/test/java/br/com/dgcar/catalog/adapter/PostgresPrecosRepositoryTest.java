package br.com.dgcar.catalog.adapter;

import static org.junit.jupiter.api.Assertions.*;
import br.com.dgcar.catalog.adapter.PostgresPrecosRepository.Referencia;
import br.com.dgcar.catalog.adapter.PostgresPrecosRepository.Tipo;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class PostgresPrecosRepositoryTest {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    private PGSimpleDataSource banco() {
        var db=new PGSimpleDataSource();db.setURL(postgres.getJdbcUrl());db.setUser(postgres.getUsername());db.setPassword(postgres.getPassword());
        MigracoesCatalog.aplicar(db);return db;
    }
    @Test void consultaListaCompletaEReportaItensAusentesOuInativos() throws Exception {
        var repo=new PostgresPrecosRepository(banco());
        repo.registrar(Tipo.PECA,1,0,"Filtro",new BigDecimal("25.30"),true);
        repo.registrar(Tipo.SERVICO,2,0,"Troca",new BigDecimal("70"),true);
        repo.registrar(Tipo.PECA,3,0,"Antiga",new BigDecimal("12"),false);
        var resultado=repo.consultar(List.of(new Referencia(Tipo.PECA,1,2),new Referencia(Tipo.SERVICO,2,1),new Referencia(Tipo.PECA,3,1),new Referencia(Tipo.PECA,4,1)));
        assertFalse(resultado.completo());assertEquals(2,resultado.itens().size());assertEquals(2,resultado.indisponiveis().size());
        assertEquals(new BigDecimal("25.30"),resultado.itens().get(0).precoUnitario());assertEquals(1,resultado.itens().get(0).versao());
        assertThrows(IllegalArgumentException.class,()->repo.consultar(List.of(new Referencia(Tipo.PECA,1,1),new Referencia(Tipo.PECA,1,2))));
        assertThrows(IllegalArgumentException.class,()->repo.registrar(Tipo.PECA,5,0,"Teste",new BigDecimal("1.001"),true));
    }
    @Test void versoesConcorrentesNaoSobrescrevemEHistoricoEConservado() throws Exception {
        var db=banco();var repo=new PostgresPrecosRepository(db);
        repo.registrar(Tipo.PECA,10,0,"Peça",new BigDecimal("10"),true);
        var inicio=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try {
            var a=pool.submit(()->{inicio.await();try{repo.registrar(Tipo.PECA,10,1,"Peça",new BigDecimal("20"),true);return true;}catch(IllegalStateException e){return false;}});
            var b=pool.submit(()->{inicio.await();try{repo.registrar(Tipo.PECA,10,1,"Peça",new BigDecimal("30"),true);return true;}catch(IllegalStateException e){return false;}});
            inicio.countDown();assertNotEquals(a.get(),b.get());
        } finally {pool.shutdownNow();}
        var atual=repo.consultar(List.of(new Referencia(Tipo.PECA,10,1))).itens().get(0);assertEquals(2,atual.versao());
        try(var c=db.getConnection();var q=c.createStatement();var r=q.executeQuery("SELECT count(*) FROM catalog_item_versoes WHERE tipo='PECA' AND referencia_id=10")){assertTrue(r.next());assertEquals(2,r.getInt(1));}
    }
}
