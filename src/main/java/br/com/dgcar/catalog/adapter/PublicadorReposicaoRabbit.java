package br.com.dgcar.catalog.adapter;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.ConnectionFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;

/** Publica reposições com confirmação e roteamento obrigatório. */
public final class PublicadorReposicaoRabbit {
 public static final String EXCHANGE="dgcar.eventos.v1",ROTA="catalog.reposicao.v1";
 private final DataSource banco;private final ConnectionFactory rabbit;private final long timeout;
 public PublicadorReposicaoRabbit(DataSource banco,ConnectionFactory rabbit,long timeout){this.banco=Objects.requireNonNull(banco);this.rabbit=Objects.requireNonNull(rabbit);if(timeout<=0)throw new IllegalArgumentException("Timeout inválido");this.timeout=timeout;}
 public boolean publicarUm()throws SQLException,IOException,TimeoutException,InterruptedException{
  try(var c=banco.getConnection()){
   c.setAutoCommit(false);
   try{
    UUID evento;String payload;
    try(var q=c.prepareStatement("""
     SELECT evento_id,jsonb_build_object('messageId',evento_id,'type','EstoqueReposto','version',1,
       'occurredAt',registrado_em,'payload',jsonb_build_object('operationId',operacao_id,'pecaId',peca_id))::text
     FROM catalog_reposicoes WHERE evento_id IS NOT NULL AND publicado_em IS NULL
     ORDER BY registrado_em,operacao_id FOR UPDATE SKIP LOCKED LIMIT 1
     """)){
     try(var r=q.executeQuery()){if(!r.next()){c.commit();return false;}evento=r.getObject(1,UUID.class);payload=r.getString(2);}
    }
    try(var conexao=rabbit.newConnection();var canal=conexao.createChannel()){
     canal.exchangeDeclare(EXCHANGE,"topic",true);
     canal.confirmSelect();var devolvida=new AtomicBoolean();canal.addReturnListener((code,text,exchange,key,props,body)->devolvida.set(true));
     var props=new AMQP.BasicProperties.Builder().contentType("application/json").deliveryMode(2).messageId(evento.toString()).type("EstoqueReposto").build();
     canal.basicPublish(EXCHANGE,ROTA,true,props,payload.getBytes(StandardCharsets.UTF_8));canal.waitForConfirmsOrDie(timeout);
     if(devolvida.get())throw new IOException("Reposição sem rota");
    }
    try(var p=c.prepareStatement("UPDATE catalog_reposicoes SET publicado_em=CURRENT_TIMESTAMP WHERE evento_id=?")){p.setObject(1,evento);p.executeUpdate();}
    c.commit();return true;
   }catch(SQLException|IOException|TimeoutException|InterruptedException|RuntimeException ex){try{c.rollback();}catch(SQLException rollback){ex.addSuppressed(rollback);}if(ex instanceof InterruptedException)Thread.currentThread().interrupt();throw ex;}
  }
 }
}
