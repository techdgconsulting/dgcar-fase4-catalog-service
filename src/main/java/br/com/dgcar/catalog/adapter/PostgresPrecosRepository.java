package br.com.dgcar.catalog.adapter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;

/** Versões de preço pertencem ao Catalog; consultas usam uma fotografia transacional. */
public final class PostgresPrecosRepository {
    public enum Tipo { PECA, SERVICO }
    public record Referencia(Tipo tipo, long id, int quantidade) {
        public Referencia {
            Objects.requireNonNull(tipo);
            if (id <= 0 || quantidade <= 0) throw new IllegalArgumentException("Referência inválida");
        }
    }
    public record Item(Referencia referencia, String descricao, BigDecimal precoUnitario, long versao) {}
    public record ItemOperacional(Tipo tipo,long id,String descricao,BigDecimal preco,boolean ativo,long versao) {}
    public record Resultado(List<Item> itens, List<Referencia> indisponiveis) {
        public Resultado { itens = List.copyOf(itens); indisponiveis = List.copyOf(indisponiveis); }
        public boolean completo() { return indisponiveis.isEmpty(); }
    }
    private final DataSource banco;
    public PostgresPrecosRepository(DataSource banco) { this.banco = Objects.requireNonNull(banco); }

    public Optional<ItemOperacional> consultarAtual(Tipo tipo,long id)throws SQLException {
        Objects.requireNonNull(tipo);if(id<=0)throw new IllegalArgumentException("Referência inválida");
        try(var c=banco.getConnection();var q=c.prepareStatement("SELECT v.descricao,v.preco_unitario,v.ativo,v.versao FROM catalog_itens i JOIN catalog_item_versoes v ON v.tipo=i.tipo AND v.referencia_id=i.referencia_id AND v.versao=i.versao WHERE i.tipo=? AND i.referencia_id=?")){
            q.setString(1,tipo.name());q.setLong(2,id);try(var r=q.executeQuery()){return r.next()?Optional.of(new ItemOperacional(tipo,id,r.getString(1),r.getBigDecimal(2),r.getBoolean(3),r.getLong(4))):Optional.empty();}
        }
    }
    public List<ItemOperacional> listarAtuais(Tipo tipo,long aposId,int limite)throws SQLException {
        Objects.requireNonNull(tipo);if(aposId<0||limite<1||limite>100)throw new IllegalArgumentException("Paginação inválida");
        try(var c=banco.getConnection();var q=c.prepareStatement("SELECT i.referencia_id,v.descricao,v.preco_unitario,v.ativo,v.versao FROM catalog_itens i JOIN catalog_item_versoes v ON v.tipo=i.tipo AND v.referencia_id=i.referencia_id AND v.versao=i.versao WHERE i.tipo=? AND i.referencia_id>? ORDER BY i.referencia_id LIMIT ?")){
            q.setString(1,tipo.name());q.setLong(2,aposId);q.setInt(3,limite);try(var r=q.executeQuery()){
                var itens=new ArrayList<ItemOperacional>();while(r.next())itens.add(new ItemOperacional(tipo,r.getLong(1),r.getString(2),r.getBigDecimal(3),r.getBoolean(4),r.getLong(5)));return itens;
            }
        }
    }

    /** expectedVersion zero cria o item; uma versão antiga nunca sobrescreve uma alteração concorrente. */
    public long registrar(Tipo tipo, long id, long expectedVersion, String descricao, BigDecimal preco, boolean ativo) throws SQLException {
        Objects.requireNonNull(tipo); Objects.requireNonNull(preco);
        if (id <= 0 || expectedVersion < 0 || descricao == null || descricao.isBlank() || descricao.length() > 500 || preco.signum() < 0)
            throw new IllegalArgumentException("Dados de catálogo inválidos");
        try { preco = preco.setScale(2, RoundingMode.UNNECESSARY); }
        catch (ArithmeticException e) { throw new IllegalArgumentException("Preço deve ter até duas casas decimais", e); }
        if (preco.precision() > 15) throw new IllegalArgumentException("Preço excede limite");
        try (var c = banco.getConnection()) {
            c.setAutoCommit(false);
            try {
                long versao;
                if (expectedVersion == 0) {
                    try (var q = c.prepareStatement("INSERT INTO catalog_itens(tipo, referencia_id, versao) VALUES (?,?,1) ON CONFLICT DO NOTHING RETURNING versao")) {
                        q.setString(1, tipo.name()); q.setLong(2, id);
                        try (var r = q.executeQuery()) { if (!r.next()) throw new IllegalStateException("Versão de catálogo divergente"); versao = r.getLong(1); }
                    }
                } else {
                    try (var q = c.prepareStatement("UPDATE catalog_itens SET versao=versao+1 WHERE tipo=? AND referencia_id=? AND versao=? RETURNING versao")) {
                        q.setString(1, tipo.name()); q.setLong(2, id); q.setLong(3, expectedVersion);
                        try (var r = q.executeQuery()) { if (!r.next()) throw new IllegalStateException("Versão de catálogo divergente"); versao = r.getLong(1); }
                    }
                }
                // Peças administradas têm dados e preço versionados conjuntamente no cadastro próprio.
                // A linha de catalog_itens já está bloqueada nesta transação, inclusive sob concorrência.
                if(tipo==Tipo.PECA){try(var q=c.prepareStatement("SELECT 1 FROM catalog_detalhes_pecas WHERE peca_id=?")){q.setLong(1,id);try(var r=q.executeQuery()){if(r.next())throw new IllegalStateException("Peça gerenciada pelo cadastro administrativo");}}}
                if(tipo==Tipo.SERVICO){try(var q=c.prepareStatement("SELECT 1 FROM catalog_detalhes_servicos WHERE servico_id=?")){q.setLong(1,id);try(var r=q.executeQuery()){if(r.next())throw new IllegalStateException("Serviço gerenciado pelo cadastro administrativo");}}}
                try (var q = c.prepareStatement("INSERT INTO catalog_item_versoes(tipo,referencia_id,versao,descricao,preco_unitario,ativo) VALUES (?,?,?,?,?,?)")) {
                    q.setString(1,tipo.name()); q.setLong(2,id); q.setLong(3,versao); q.setString(4,descricao); q.setBigDecimal(5,preco); q.setBoolean(6,ativo); q.executeUpdate();
                }
                c.commit(); return versao;
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    public Resultado consultar(List<Referencia> referencias) throws SQLException {
        try (var c = banco.getConnection()) {
            c.setReadOnly(true); c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ); c.setAutoCommit(false);
            var resultado = consultar(c, referencias);
            c.commit();
            return resultado;
        }
    }

    static Resultado consultar(Connection c, List<Referencia> referencias) throws SQLException {
        Objects.requireNonNull(referencias);
        if (referencias.isEmpty() || referencias.size() > 1000) throw new IllegalArgumentException("Lista de referências inválida");
        var unicos = new HashSet<String>();
        for (var ref : referencias) {
            Objects.requireNonNull(ref);
            if (!unicos.add(ref.tipo() + ":" + ref.id())) throw new IllegalArgumentException("Referência duplicada");
        }
        var itens = new ArrayList<Item>(); var indisponiveis = new ArrayList<Referencia>();
            try (var q = c.prepareStatement("""
                SELECT v.descricao,v.preco_unitario,v.versao,v.ativo
                  FROM catalog_itens i JOIN catalog_item_versoes v
                    ON v.tipo=i.tipo AND v.referencia_id=i.referencia_id AND v.versao=i.versao
                 WHERE i.tipo=? AND i.referencia_id=?
                """)) {
                for (var ref : referencias) {
                    q.setString(1,ref.tipo().name()); q.setLong(2,ref.id());
                    try (var r=q.executeQuery()) {
                        if (!r.next() || !r.getBoolean(4)) indisponiveis.add(ref);
                        else itens.add(new Item(ref,r.getString(1),r.getBigDecimal(2),r.getLong(3)));
                    }
                }
            }
        return new Resultado(itens,indisponiveis);
    }
}
