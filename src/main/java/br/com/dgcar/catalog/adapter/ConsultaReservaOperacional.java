package br.com.dgcar.catalog.adapter;

import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;

/** Leitura operacional da reserva e dos movimentos no banco proprietário do Catalog. */
public final class ConsultaReservaOperacional {
 private final DataSource db;
 public ConsultaReservaOperacional(DataSource db){this.db=Objects.requireNonNull(db);}
 public String consultar(UUID reserva)throws SQLException{
  Objects.requireNonNull(reserva);
  try(var c=db.getConnection();var q=c.prepareStatement("""
   SELECT jsonb_build_object('reservaId',t.reserva_id,'osId',t.os_id,'sagaId',t.saga_id,'tentativaId',t.operacao_id,'resultado',t.resultado,
    'itens',COALESCE((SELECT jsonb_agg(jsonb_build_object('pecaId',i.peca_id,'quantidade',i.quantidade,'consumida',i.quantidade_consumida,'liberada',i.quantidade_liberada,'saldo',i.quantidade-i.quantidade_consumida-i.quantidade_liberada) ORDER BY i.peca_id) FROM catalog_tentativa_itens i WHERE i.operacao_id=t.operacao_id),'[]'::jsonb),
    'movimentos',COALESCE((SELECT jsonb_agg(jsonb_build_object('operacaoId',m.operacao_id,'tipo',m.tipo,'concluida',m.concluida,'evento',CASE WHEN b.evento_id IS NULL THEN NULL ELSE jsonb_build_object('messageId',b.evento_id,'type',b.tipo,'version',2,'occurredAt',b.criado_em,'correlationId',b.correlation_id,'causationId',b.causation_id,'sagaId',b.saga_id,'osId',b.os_id,'payload',jsonb_build_object('operationId',b.operacao_id,'reservaId',b.reserva_id,'itens',b.itens,'orcamentoId',t.orcamento_id,'orcamentoVersao',t.orcamento_versao)) END,'publicadoEm',b.publicado_em) ORDER BY m.operacao_id) FROM catalog_movimentos_reserva m LEFT JOIN catalog_outbox b ON b.operacao_id=m.operacao_id AND b.tipo=CASE WHEN m.tipo='CONSUMO' THEN 'PecasBaixadas' ELSE 'ReservaLiberada' END WHERE m.reserva_id=t.reserva_id),'[]'::jsonb),
    'rejeicoes',COALESCE((SELECT jsonb_agg(jsonb_build_object('mensagemId',r.mensagem_id,'operacaoId',r.operacao_id,'codigo',r.codigo,'motivo',r.motivo,'comando',r.comando,'registradoEm',r.registrado_em) ORDER BY r.registrado_em,r.mensagem_id,r.conteudo_sha256) FROM catalog_rejeicoes_movimento r WHERE r.reserva_id=t.reserva_id),'[]'::jsonb))::text
   FROM catalog_tentativas_reserva t WHERE t.reserva_id=? AND t.resultado='RESERVADA'
   """)){q.setObject(1,reserva);try(var r=q.executeQuery()){return r.next()?r.getString(1):null;}}
 }
}
