package br.com.dgcar.catalog.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import javax.sql.DataSource;

/** Registra uma resposta imutável por operação, junto com sua intenção de publicação. */
public final class ConsultaPrecosMensageria {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final DataSource banco;
    public ConsultaPrecosMensageria(DataSource banco) { this.banco = java.util.Objects.requireNonNull(banco); }

    public void receber(byte[] corpo) throws SQLException {
        if (corpo.length > 65536) throw new IllegalArgumentException("Mensagem excede limite");
        try {
            JsonNode n = JSON.readTree(corpo);
            if (!"ConsultarPrecos".equals(texto(n,"type")) || numero(n,"version") != 2) throw new IllegalArgumentException("Tipo ou versão inválidos");
            UUID mensagem=uuid(n,"messageId"), saga=uuid(n,"sagaId"), os=uuid(n,"osId");
            Instant.parse(texto(n,"occurredAt")); String correlacao=texto(n,"correlationId");
            if(correlacao.length()>128)throw new IllegalArgumentException("Correlação excede limite");
            var p=n.path("payload"); UUID operacao=uuid(p,"operationId"), diagnostico=uuid(p,"diagnosticoId");
            var array=p.path("itens"); if(!array.isArray()||array.isEmpty()||array.size()>1000)throw new IllegalArgumentException("Itens inválidos");
            var referencias=new ArrayList<PostgresPrecosRepository.Referencia>();
            for(var item:array) {
                long qtd=numero(item,"quantidade"); if(qtd>Integer.MAX_VALUE)throw new IllegalArgumentException("Quantidade inválida");
                referencias.add(new PostgresPrecosRepository.Referencia(PostgresPrecosRepository.Tipo.valueOf(texto(item,"tipo")),numero(item,"referenciaId"),(int)qtd));
            }
            try(var c=banco.getConnection()) {
                c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);c.setAutoCommit(false);
                try {
                    try(var q=c.prepareStatement("SELECT comando=CAST(? AS jsonb) FROM catalog_consultas_precos WHERE operacao_id=?")) {
                        q.setString(1,n.toString());q.setObject(2,operacao);
                        try(var r=q.executeQuery()) {if(r.next()){if(!r.getBoolean(1))throw new IllegalArgumentException("Operação conflitante");c.commit();return;}}
                    }
                    var resultado=PostgresPrecosRepository.consultar(c,referencias);
                    UUID evento=UUID.randomUUID();
                    var resposta=JSON.createObjectNode().put("messageId",evento.toString()).put("type","PrecosConsultados").put("version",2)
                        .put("occurredAt",Instant.now().toString()).put("correlationId",correlacao).put("causationId",mensagem.toString()).put("sagaId",saga.toString()).put("osId",os.toString());
                    var payload=resposta.putObject("payload").put("operationId",operacao.toString()).put("diagnosticoId",diagnostico.toString()).put("completo",resultado.completo());
                    var itens=payload.putArray("itens");
                    for(var i:resultado.itens())itens.addObject().put("tipo",i.referencia().tipo().name()).put("referenciaId",i.referencia().id()).put("quantidade",i.referencia().quantidade()).put("descricao",i.descricao()).put("precoUnitario",i.precoUnitario()).put("versaoCatalogo",i.versao());
                    var indisponiveis=payload.putArray("indisponiveis");
                    for(var i:resultado.indisponiveis())indisponiveis.addObject().put("tipo",i.tipo().name()).put("referenciaId",i.id()).put("quantidade",i.quantidade());
                    try(var q=c.prepareStatement("INSERT INTO catalog_consultas_precos(operacao_id,comando,evento_id,resposta) VALUES (?,CAST(? AS jsonb),?,CAST(? AS jsonb))")) {
                        q.setObject(1,operacao);q.setString(2,n.toString());q.setObject(3,evento);q.setString(4,resposta.toString());q.executeUpdate();
                    }
                    c.commit();
                } catch(SQLException|RuntimeException e){c.rollback();throw e;}
            }
        } catch(IllegalArgumentException e){throw e;} catch(IOException|java.time.DateTimeException e){throw new IllegalArgumentException("Comando inválido",e);}
    }
    private static String texto(JsonNode n,String k){if(n==null||!n.path(k).isTextual()||n.path(k).asText().isBlank())throw new IllegalArgumentException("Campo inválido: "+k);return n.path(k).asText();}
    private static UUID uuid(JsonNode n,String k){return UUID.fromString(texto(n,k));}
    private static long numero(JsonNode n,String k){var v=n.path(k);if(!v.isIntegralNumber()||!v.canConvertToLong()||v.longValue()<=0)throw new IllegalArgumentException("Número inválido: "+k);return v.longValue();}
}
