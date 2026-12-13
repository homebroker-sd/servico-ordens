# servico-ordens

Livro de ofertas (order book) de cripto. Uma compra só executa contra uma venda de **outro usuário** que já esteja no
livro, e vice-versa. Veja o guia completo do projeto no repositório `homebroker-front`.

## API

| Método | Caminho | Descrição |
|---|---|---|
| `POST` | `/api/ordens` | Cria ordem. Cabeçalho `Idempotency-Key` obrigatório. Corpo: `contaId`, `ticker` (`BTC`), `lado` (`COMPRA`/`VENDA`), `tipo` (`LIMITE`/`MERCADO`), `quantidade`, `preco` (só limitada) |
| `GET` | `/api/ordens?contaId=1` | Últimas ordens (da conta, se informada) |
| `GET` | `/api/ordens/{id}` | Uma ordem |
| `DELETE` | `/api/ordens/{id}?contaId=1` | Cancela e devolve a reserva restante |
| `GET` | `/api/ordens/livro/BTC` | Profundidade do livro (12 níveis de cada lado) |
| `GET` | `/api/ordens/negocios?ticker=BTC` | Últimos negócios |
| `GET` | `/api/ordens/ativos` | Ativos negociáveis |
| `GET` | `/api/ordens/metricas` | Contadores (ordens, negócios, pendências de liquidação, esperas por lock) |

## Fluxo de uma ordem

1. Mesma `Idempotency-Key` → devolve a ordem já existente.
2. Valida ativo e preço (limitada: no máximo 10% longe da cotação da Binance; a mercado: limite na borda dessa banda).
3. Reserva na carteira: compra bloqueia `quantidade × preço limite` em USDT; venda bloqueia o ativo.
4. Com o lock do ativo: casa com o lado oposto (preço-tempo, ao preço de quem já estava no livro) e grava os negócios.
5. Fora do lock: liquida cada negócio na carteira em paralelo; se falhar, repete até conseguir (idempotente).
6. Ordem a mercado sem contraparte suficiente é cancelada e a reserva restante volta.

## Pacotes

- `livro` — `LivroOfertas` (o motor, Java puro) e `GerenciadorLivros` (um lock justo por ativo).
- `service` — `OrdemService` (orquestração), `LiquidacaoService` (liquidação assíncrona com retry).
- `client` — clientes HTTP da carteira (com retry e backoff) e das cotações (com cache de 3 s).

## Testes

`LivroOfertasConcorrenteTest` testa o motor sem Spring: prioridade preço-tempo, compra sem vendedor, auto-negociação e
um estresse com 64 threads × 300 ordens em 3 ativos que confere que nenhum dinheiro ou ativo é criado ou destruído.

```bash
./mvnw test
```

Configuração em `application.properties` (`ordens.ativos`, `ordens.banda-preco`, URLs dos serviços). O banco H2 fica em
`./data/` para as ordens abertas sobreviverem a um reinício.
