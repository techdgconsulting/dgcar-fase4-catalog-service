# Catalog Service — Fase 4

`GET /v1/estoque/{pecaId}/disponibilidade?quantidade=N` consulta o saldo disponível para GESTOR, assim como a reposição administrativa. A resposta compara a quantidade solicitada ao estoque físico menos reservas; é uma fotografia e não efetua reserva. A decisão e seus limites estão nas ADRs 207 e 179 do repositório de documentação.

GESTOR configura o limite de peças ainda não vinculadas ao cadastro administrativo por `PUT /v1/estoque/{pecaId}/minimo` com `{"estoqueMinimo":5}` e consulta `GET /v1/estoque/baixo?aposId=0&limite=50`. Para peças administradas, o mínimo é atualizado no cadastro versionado; a rota anterior retorna 409. O alerta usa estoque físico menor ou igual ao limite, padrão cinco; o retorno informa também o saldo disponível após reservas. A migration V11 deve ser aplicada pelo serviço atualizado. Consulte ADR-208.

As respostas de consulta e listagem administrativas de peças incluem `estoqueBaixo`: o campo é verdadeiro quando o estoque físico é menor ou igual ao mínimo. A quantidade disponível após reservas permanece separada; veja ADR-210.

`POST /v1/pecas` permite ao GESTOR cadastrar uma peça sem fornecer ID; o Catalog gera o identificador com a sequência da migration V15. O contrato aceita nome, descrição, quantidade em estoque, valor unitário e mínimo opcional. A criação com PostgreSQL e a migration ainda precisam de validação; veja ADR-210.

Na atualização versionada de peça, `quantidadeEstoque` pode ajustar o saldo físico e é recusado quando inferior às reservas existentes; se omitido, o saldo é preservado. O PUT sem versão aceita o corpo da Fase 3, exige quantidade em estoque, preserva o mínimo quando omitido e retorna a peça atualizada. A gravação e a concorrência ainda precisam de validação com PostgreSQL.

GESTOR registra baixa administrativa em `POST /v1/estoque/{pecaId}/baixas` com `operacaoId` UUID, `quantidade` positiva e `motivo`. O Catalog registra o responsável do token e aplica a baixa uma única vez; a operação não pode consumir o saldo reservado. A migration V12 acompanha a mudança. Consulte ADR-209.

GESTOR consulta e cadastra peças por `GET` e `PUT /v1/pecas/{pecaId}`. O identificador é informado pelo cliente da API; `versaoEsperada=0` cria com saldo inicial e uma versão positiva atualiza os dados, podendo ajustar o estoque conforme descrito acima. Ao atualizar uma peça sem registro de estoque, o cadastro cria saldo zero; reservas existentes são preservadas. `DELETE /v1/pecas/{pecaId}` remove a peça das consultas administrativas, preservando saldo e histórico, e impede novas reservas; a opção com `versaoEsperada=N` mantém o controle de versão. A migration V13 acrescenta a descrição administrativa; o endpoint anterior de preços recusa escrita em peças gerenciadas por esse cadastro. Consulte ADR-210.

`GET /v1/pecas` e `GET /v1/servicos` retornam todos os itens ativos quando não há parâmetros; com `aposId` ou `limite`, retornam páginas de até 100 itens. A consulta administrativa por identificador retorna 404 após exclusão. A listagem com mais de 100 itens ainda requer validação com PostgreSQL.

`GET /v1/pecas/estoque-baixo` retorna ao GESTOR todas as peças ativas cujo estoque físico é menor ou igual ao mínimo, com os dados cadastrais da peça. A consulta paginada resumida em `/v1/estoque/baixo` continua disponível. A gravação e a consulta com PostgreSQL ainda precisam de validação na AWS.

O GESTOR também pode usar `GET /v1/pecas/{id}/disponibilidade?quantidade=N`, `PATCH /v1/pecas/{id}/repor-estoque?quantidade=N` e `PATCH /v1/pecas/{id}/baixar-estoque?quantidade=N`, conforme os fluxos da Fase 3. A reposição gera evento para a Saga e a baixa respeita as reservas. Cada PATCH é uma nova operação: para retentativas idempotentes, use as rotas `/v1/estoque/{id}/reposicoes` ou `/baixas` com identificador de operação. As gravações e a integração ainda precisam de validação na AWS.

Nos cadastros administrativos de peças e serviços, o valor informado é validado no intervalo de 0,01 a 999.999,99 e arredondado para duas casas decimais, seguindo a persistência da Fase 3. A validação do valor persistido com PostgreSQL está pendente na AWS.

Após exclusão, consultas de estoque e disponibilidade e novas reposições, baixas ou alterações de mínimo recusam a peça. Repetições de reposições ou baixas já concluídas preservam seu resultado original; a validação com PostgreSQL e concorrência ainda está pendente.

GESTOR usa `POST /v1/servicos` para criar serviço com identificador gerado pela sequência da migration V16, além de `GET /v1/servicos` e `GET`, `PUT` ou `DELETE /v1/servicos/{servicoId}`. O PUT sem versão atualiza o serviço e retorna seus dados, enquanto o PUT com versão esperada mantém a verificação de concorrência. O DELETE aceita operação sem versão ou com versão esperada e preserva uma versão inativa para histórico. A consulta administrativa retorna 404 após exclusão. A migration V14 adiciona descrição e tempo estimado. Serviços gerenciados não aceitam escrita pelo endpoint antigo de preços. A sequência, criação, atualização, exclusões e colisões ainda precisam de validação com PostgreSQL. Consulte ADR-211.

Na execução local de `mvn -B -ntp clean verify` em 13/12/2026, 36 testes passaram sem ignorados; JaCoCo registrou 741/814 linhas (91,03%), o gate de 90% passou e SpotBugs não encontrou problemas de alta prioridade. O workflow remoto ainda não foi executado.

Para consulta operacional de reservas, configure `CATALOG_HTTP_LOCAL=true`, `CATALOG_HTTP_PORT` (padrão 8086), `CATALOG_PUBLIC_KEY_FILE`, `CATALOG_TOKEN_ISSUER`, `CATALOG_TOKEN_AUDIENCE` e `CATALOG_TOKEN_KEY_ID`. A API `GET /v1/reservas/{reservaId}` exige ATENDENTE ou GESTOR e não altera estoque. `CATALOG_HTTP_BIND` aceita `127.0.0.1` (padrão) ou `0.0.0.0`, sujeito a controles de rede e transporte. Consulte `openapi/catalog-service.yaml`, ADR-159 e ADR-010.

A consulta também apresenta o histórico de comandos de movimento rejeitados após a decodificação, com motivo e comando original, conforme a ADR-161. A existência de rejeição histórica não comprova que a divergência ainda exista. Comandos malformados continuam na fila de falhas, sem associação confiável à reserva.

O módulo contém adaptadores PostgreSQL para reserva integral, baixa e liberação de peças e publicação dos fatos pelo outbox. O processo executável aplica migrations Flyway, declara a topologia e inicia o publicador e os consumidores de comandos de reserva, uso e liberação.

Para compilar e testar, execute `mvn package` com Java 17 ou superior, Maven e Docker ativo. Os testes de integração usam PostgreSQL e RabbitMQ temporários.

O `Dockerfile` empacota o JAR gerado em `target` e executa o processo como usuário não privilegiado. A preparação do Deployment local e suas limitações estão em `dgcar-fase4-infra-k8s/catalog/README.md` e na ADR-008. A API local não é exposta pelo manifesto inicial.

Antes de executar o JAR, configure `CATALOG_JDBC_URL`, `CATALOG_DB_USER`, `CATALOG_DB_PASSWORD` e `CATALOG_RABBIT_URI` no ambiente. Use credenciais e conexões apropriadas ao ambiente; não as versione. Execute `java -jar target/catalog-service-0.1.0-SNAPSHOT.jar`. O PostgreSQL e o RabbitMQ devem estar disponíveis na inicialização.

Os intervalos opcionais em milissegundos são `CATALOG_OUTBOX_IDLE_MS` (1000), `CATALOG_OUTBOX_RETRY_MS` (1000), `CATALOG_OUTBOX_RETRY_MAX_MS` (30000) e `CATALOG_RABBIT_CONFIRM_MS` (5000). O processador encerra por interrupção no desligamento.

Mensagens sem fila vinculada permanecem no outbox. Uma falha após confirmação do broker e antes do commit pode gerar duplicidade; consumidores precisam ser idempotentes. Não há garantia de ordem entre publicadores.

O comando SolicitarReservaPecas v2 é consumido pela fila catalog.reserva.comandos.v2; comandos inválidos ou conflitantes são encaminhados à fila durável catalog.reserva.falhas.v2. Erros técnicos mantêm o comando para retentativa. A migration V4 não preenche orçamento e versão para reservas antigas; esses registros exigem plano de migração antes de uso com dados existentes. O processo de outbox não comprova o funcionamento da Saga completa.

Os comandos RegistrarUsoPecas e LiberarReserva usam a fila catalog.movimentos.comandos.v2; comandos inválidos são encaminhados à fila catalog.movimentos.falhas.v2. Uma reserva só pode ser movimentada pela Saga e pela OS associadas. As filas de falhas contêm o corpo original e exigem controle de acesso, retenção e monitoramento. A API operacional local ainda não oferece o CRUD completo de catálogo; execução remota do CI e deploy automatizado permanecem pendentes. As validações distribuídas e seus limites estão na documentação do projeto.

Na execução local de `mvn test` em 12/12/2026, após a inclusão da consulta de estoque, os 31 testes passaram, sem testes ignorados. O JaCoCo registrou 650 de 709 linhas (91,68%) e 405 de 612 desvios (66,18%). O relatório local está em `target/site/jacoco/index.html`.

Em 13/12/2026, a suíte completa executada com `mvn package` aprovou 32 testes, sem falhas ou ignorados. O JaCoCo registrou 703 de 762 linhas (92,26%) e 443 de 676 desvios (65,53%). A execução inclui publicação de reposição, ausência de rota e repetição concorrente da operação; os limites da integração distribuída estão na ADR-180.

Após a recuperação de topologia RabbitMQ, `mvn clean package` aprovou 33 testes, sem falhas ou ignorados, com 708 de 767 linhas (92,31%) e 443 de 676 desvios (65,53%). O processamento após recriação do broker também foi validado no kind local. A ADR-181 detalha a redeclaração, as evidências e os limites de durabilidade.

O servidor operacional é habilitado por `CATALOG_HEALTH_ENABLED=true`; `CATALOG_HEALTH_PORT` define a porta, com padrão 8081. `GET /live` verifica as threads do runtime e `GET /ready` também verifica conectividade com PostgreSQL e a topologia própria no RabbitMQ. Os endpoints escutam nas interfaces do processo e não são autenticados; restrinja seu acesso no ambiente. A ADR-182 descreve as limitações e a validação no kind. Após essa inclusão, `mvn clean package` aprovou 36 testes sem falhas ou ignorados, com 739 de 813 linhas (90,90%) e 464 de 706 desvios (65,72%).

## Integração contínua

O workflow `.github/workflows/ci.yml` executa em push, pull request e acionamento manual. Ele roda `mvn -B -ntp clean verify`, exige cobertura mínima de 90% das linhas com JaCoCo, bloqueia achados de alta prioridade do SpotBugs, constrói a imagem e valida `k8s/deployment.yaml` com kubeconform. Os relatórios são disponibilizados pelo workflow como artefato, quando gerados. Os testes usam Docker e Testcontainers.

Em 13/12/2026, o comando Maven passou localmente com 36 testes, sem falhas ou ignorados, e 90,90% de linhas; o SpotBugs não identificou achados de alta prioridade. A imagem foi construída e o manifesto passou no kubeconform. O Maven local usou Java 21, com compilação para Java 17; o workflow está configurado para Java 17. O repositório ainda não tem remoto configurado, portanto a execução no GitHub e a proteção de branch não foram verificadas. O workflow não publica imagem nem faz deploy.

O Deployment local é mantido também em `dgcar-fase4-infra-k8s/catalog/deployment.yaml`: sincronize e revise as duas cópias ao modificá-lo. A ADR-183 registra a decisão e os limites.

## Deploy por digest

O workflow manual `.github/workflows/deploy.yml` é restrito à branch padrão e executa testes, cobertura, SpotBugs e validação do manifesto antes de publicar no GHCR. O job de deploy usa o digest obtido no build, faz validação no servidor, aplica o Deployment e aguarda o rollout. Ele usa o ambiente GitHub `catalog-deploy`, o Secret `CATALOG_KUBECONFIG_B64` e as variáveis `CATALOG_KUBE_CONTEXT` e `CATALOG_KUBE_NAMESPACE`.

Para uma futura execução remota, configure o repositório, as permissões de escrita de pacotes, o ambiente GitHub e o acesso Kubernetes restrito ao namespace. O namespace precisa conter o Secret de aplicação `catalog-conexoes`, as dependências acessíveis e autorização para fazer pull da imagem GHCR, inclusive credencial de pull quando necessária. Um kubeconfig com plugins de autenticação externos exige que o runner também tenha esses plugins. Não versione kubeconfigs ou credenciais.

O utilitário pode ser executado localmente com destino explícito:

```text
python scripts/deploy_catalog.py --kubeconfig <arquivo> --context <contexto> --namespace <namespace> --image <repositorio@sha256:digest> --dry-run
```

Remova `--dry-run` somente ao executar o deploy pretendido. O script valida o recurso no servidor antes de aplicá-lo e falha se o rollout ou a verificação do digest não passar. Ele não desfaz migrations ou executa rollback automático. Em 13/12/2026, o fluxo local foi validado no kind com uma imagem previamente carregada por digest, sem publicação no registry; seis testes do utilitário e actionlint passaram. O fluxo GHCR e o workflow remoto ainda não foram executados. Veja a ADR-184.

O identificador distribuído `osId` é UUID nos comandos e eventos versão 2. A migration V5 só é aplicada automaticamente quando não há reservas ou eventos antigos; bases com dados numéricos exigem mapeamento e reconciliação antes da atualização. Consulte a ADR-004.

O catálogo mantém versões de descrições e preços de peças e serviços em PostgreSQL. A consulta por mensageria retorna a versão dos itens ativos e identifica referências ausentes ou inativas; a resposta é preservada por operação para reentregas. As ADRs 112 e 113 em dgcar-fase4-docs descrevem as decisões. `PUT /v1/itens/{tipo}/{id}` registra uma versão pela API local, com versão esperada para controle de concorrência; veja ADR-175 e OpenAPI. Essa operação não cria estoque e não substitui o CRUD completo da Fase 3.

`GET /v1/itens/{tipo}/{id}` consulta a versão atual de preço, inclusive de item inativo, sem informar saldo de estoque. A versão retornada pode ser usada na próxima atualização; mudanças concorrentes são rejeitadas. Veja ADR-176.

`GET /v1/itens/{tipo}` lista preços atuais por tipo, inclusive inativos, ordenados por identificador. A paginação usa `aposId` e `limite` de 1 a 100 (padrão 50); veja ADR-177. A lista não inclui estoque.

`GET /v1/estoque/{pecaId}` apresenta estoque físico, reservado e disponível para ATENDENTE ou GESTOR. A consulta é uma fotografia e não reserva peças; veja ADR-178. Uma peça com preço cadastrado pode não ter registro de estoque.

`POST /v1/estoque/{pecaId}/reposicoes` registra quantidade positiva usando um UUID de operação para idempotência. A peça deve existir no catálogo de preços; a operação inicializa o estoque se necessário. Repetições retornam o saldo original da operação. O evento de reposição é publicado pela outbox para processamento assíncrono do OS; veja ADRs 179 e 180.
