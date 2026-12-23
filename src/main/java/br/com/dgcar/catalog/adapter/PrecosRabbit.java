package br.com.dgcar.catalog.adapter;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.ConnectionFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;

public final class PrecosRabbit {
    public static final String EX_COMANDOS="dgcar.comandos.v1", ROTA_COMANDO="catalog.precos.consultar.v2", FILA="catalog.precos.comandos.v2",
        FALHAS="catalog.precos.falhas.v2", EX_EVENTOS="dgcar.eventos.v1", ROTA_EVENTO="catalog.precos.v2";
    private final ConnectionFactory rabbit; private final DataSource banco; private final ConsultaPrecosMensageria consultas; private final long timeout;
    public PrecosRabbit(DataSource banco,ConnectionFactory rabbit,long timeout){
        this.banco=java.util.Objects.requireNonNull(banco);this.rabbit=java.util.Objects.requireNonNull(rabbit);
        if(timeout<=0)throw new IllegalArgumentException("Timeout inválido");this.timeout=timeout;this.consultas=new ConsultaPrecosMensageria(banco);
    }
    public static void declarar(Channel c)throws IOException {
        c.exchangeDeclare(EX_COMANDOS,"topic",true);c.exchangeDeclare(EX_EVENTOS,"topic",true);
        c.queueDeclare(FILA,true,false,false,null);c.queueDeclare(FALHAS,true,false,false,null);c.queueBind(FILA,EX_COMANDOS,ROTA_COMANDO);
    }
    public boolean consumirUm()throws IOException,TimeoutException,InterruptedException,SQLException {
        try(var conn=rabbit.newConnection();var canal=conn.createChannel()) {
            declarar(canal);
            var entrega=canal.basicGet(FILA,false);if(entrega==null)return false;
            try{consultas.receber(entrega.getBody());canal.basicAck(entrega.getEnvelope().getDeliveryTag(),false);}
            catch(IllegalArgumentException e){publicar(canal,"",FALHAS,entrega.getBody(),null);canal.basicAck(entrega.getEnvelope().getDeliveryTag(),false);}
            return true;
        }
    }
    public boolean publicarUm()throws SQLException,IOException,TimeoutException,InterruptedException {
        try(var c=banco.getConnection()){c.setAutoCommit(false);
            try {
                UUID id;String resposta;
                try(var q=c.prepareStatement("SELECT evento_id,resposta::text FROM catalog_consultas_precos WHERE publicado_em IS NULL ORDER BY criado_em,evento_id FOR UPDATE SKIP LOCKED LIMIT 1");var r=q.executeQuery()) {
                    if(!r.next()){c.commit();return false;}id=r.getObject(1,UUID.class);resposta=r.getString(2);
                }
                try(var conn=rabbit.newConnection();var canal=conn.createChannel()){canal.exchangeDeclare(EX_EVENTOS,"topic",true);publicar(canal,EX_EVENTOS,ROTA_EVENTO,resposta.getBytes(StandardCharsets.UTF_8),id);}
                try(var q=c.prepareStatement("UPDATE catalog_consultas_precos SET publicado_em=CURRENT_TIMESTAMP WHERE evento_id=?")){q.setObject(1,id);q.executeUpdate();}
                c.commit();return true;
            }catch(SQLException|IOException|TimeoutException|InterruptedException|RuntimeException e){c.rollback();if(e instanceof InterruptedException)Thread.currentThread().interrupt();throw e;}
        }
    }
    private void publicar(Channel canal,String exchange,String rota,byte[] corpo,UUID id)throws IOException,InterruptedException,TimeoutException {
        canal.confirmSelect();var retornada=new AtomicBoolean();canal.addReturnListener((code,text,ex,key,props,body)->retornada.set(true));
        var builder=new AMQP.BasicProperties.Builder().contentType("application/json").deliveryMode(2);
        if(id!=null)builder.messageId(id.toString());
        canal.basicPublish(exchange,rota,true,builder.build(),corpo);canal.waitForConfirmsOrDie(timeout);
        if(retornada.get())throw new IOException("Mensagem sem rota");
    }
}
