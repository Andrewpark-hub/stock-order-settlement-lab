# 증권 주문, 체결, 결제 백엔드를 Spring으로 만들어 보기

![Java](https://img.shields.io/badge/Java-21-007396?style=flat-square&logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-6DB33F?style=flat-square&logo=springboot)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-4169E1?style=flat-square&logo=postgresql&logoColor=white)
![Redis](https://img.shields.io/badge/Redis-7-DC382D?style=flat-square&logo=redis&logoColor=white)
![Kafka](https://img.shields.io/badge/Kafka-3.9-231F20?style=flat-square&logo=apachekafka)
![Docker](https://img.shields.io/badge/Docker-Testcontainers-2496ED?style=flat-square&logo=docker&logoColor=white)
[![JUnit tests](https://github.com/Andrewpark-hub/stock-order-settlement-lab/actions/workflows/test.yml/badge.svg)](https://github.com/Andrewpark-hub/stock-order-settlement-lab/actions/workflows/test.yml)
![Level](https://img.shields.io/badge/scope-learning%20lab-orange?style=flat-square)

요즘 레포가 거의 다 스테이블코인이었습니다. [KRWS](https://github.com/Andrewpark-hub/krw-stablecoin-lab)에 단계를 하나씩 쌓고, 동결 권한으로 논문을 쓰다 보니 두 달 동안 Solidity만 만졌습니다. 그러다 보니 다른 것도 해 보고 싶어졌습니다. 증권사 IT로 가고 싶은데 정작 증권사 시스템의 제일 기본인 "주문이 들어와서 체결되고 돈이 오가는 과정"은 한 번도 코드로 짜 본 적이 없었거든요. 그래서 이번엔 블록체인 없이 **주문 접수, 호가창 매칭, 정정과 취소, T+2 결제**까지 Spring Boot로 만들어 봤습니다. DB는 PostgreSQL, 현재가와 중복 주문 막기는 Redis, 체결 통보는 Outbox 패턴을 거쳐 Kafka로 보내고, 테스트는 Testcontainers로 이 셋을 진짜 Docker 컨테이너로 띄워서 돌립니다. JUnit 테스트 28개가 통과합니다.

> ⚠️ 이 저장소는 **학습용**입니다. 로그인이 없어서 누구나 아무 계좌로 주문하고 남의 주문을 취소할 수 있고, 수수료와 세금도 없습니다. 실제 거래소 규칙(호가 단위, 상하한가, 시장가 주문)도 빠져 있습니다. 어떤 코드도 프로덕션용이 아닙니다.

---

## 프로젝트 핵심 요소

1. **주문 가능 금액은 "예수금 - 묶인 돈"이고, 동시에 들어와도 한 번에 하나씩 검사한다**
   - 매수 주문을 내면 `가격 × 수량`만큼 예수금을 묶고(`cashOnHold`), 매도 주문을 내면 그만큼 주식을 묶는다(`quantityOnHold`). 다음 주문은 묶이지 않은 나머지로만 낼 수 있다 (`openOrders_lockCashAndShares`)
   - 검사는 계좌 행을 `SELECT ... FOR UPDATE`로 잠그고 한다. 50만 원 있는 계좌로 10만 원짜리 매수 주문 10개를 동시에 넣으면 5개만 접수된다 (`tenBuysAtOnce_onlyAsManyAsCashAllows`)
   - 이 잠금을 일반 조회(`findById`)로 바꾸고 같은 테스트를 세 번 돌렸더니 세 번 다 **10개가 전부 접수**됐다. 50만 원으로 100만 원어치 주문이 걸린 것이다

2. **호가창 매칭은 가격 우선, 시간 우선. 체결가는 먼저 와 있던 주문의 가격**
   - 매수 주문이 들어오면 매도 주문 중 싼 것부터, 가격이 같으면 먼저 들어온 것부터 맞춘다 (`pricePriority_cheaperSellFillsFirst`, `timePriority_samePriceEarlierFillsFirst`). 다 못 맞추면 남은 수량은 호가창에 남는다 (`partialFill_restStaysInOrderbook`)
   - 70,000원에 사겠다고 냈는데 69,000원짜리 매도가 이미 있으면 69,000원에 체결된다. 70만 원을 묶었다가 1만 원은 바로 풀어 주고, 69만 원은 결제일까지 묶어 둔다 (`tradeAtRestingPrice_buyerGetsDifferenceBack`)
   - 같은 계좌의 매수와 매도는 서로 맞추지 않는다. 자기 주문끼리 사고팔아서 거래량을 부풀리는 걸 막는 규칙이다 (`sameAccountOrders_doNotMatch`)

3. **체결과 결제는 따로. 결제일(T+2)이 돼야 돈과 주식의 주인이 바뀐다**
   - 체결되면 매매일(T)과 결제일(T+2, 주말은 건너뜀)을 같이 저장한다. 화요일 체결이면 목요일, 금요일 체결이면 다음 주 화요일이다 (`BusinessDaysTest`)
   - `POST /settlements/run?date=`을 돌려야 매수자의 묶인 돈이 빠져나가고 주식이 들어온다. T+1에 돌리면 아무것도 안 바뀌고, 같은 날짜로 두 번 돌려도 두 번 결제되지 않는다 (`settlement_movesCashAndSharesOnTPlus2`)
   - 정정은 가격을 바꾸면 시간 순서를 잃고 맨 뒤로 간다. 수량을 줄이는 건 순서를 유지한다. 수량을 늘리는 정정은 안 받는다 (`modifyPrice_losesTimePriority`, `modifyQuantity_onlyDown_andReleasesHold`)

---

## 시스템 아키텍처 & 라이프사이클 흐름

매수 주문 하나가 들어와서 체결되고, 체결 통보가 나가고, 이틀 뒤 결제되기까지의 흐름입니다. 1~5번은 하나의 DB 트랜잭션이고, Redis와 Kafka로는 커밋이 끝난 뒤에만 보냅니다.

```mermaid
sequenceDiagram
    autonumber
    actor U as 투자자
    participant API as OrderController
    participant R as Redis
    participant Svc as OrderService
    participant DB as PostgreSQL
    participant Pub as TradeExecutedPublisher
    participant K as Kafka (executions)
    participant N as ExecutionNoticeConsumer

    Note over U, DB: [1] 주문 접수와 매칭 (OrderService.place, 한 트랜잭션)
    U->>API: POST /orders (X-Order-Key: k1)
    API->>R: SETNX order-key:k1 (10분), 이미 있으면 409
    API->>Svc: place(BUY 70,000 × 10)
    Svc->>DB: 종목 행 잠금 → 계좌 행 잠금 (FOR UPDATE)
    Svc->>DB: 주문 가능 금액 검사, 700,000원 묶기, 주문 저장
    Svc->>DB: 매도 주문 조회 (가격 오름차순, 시간 오름차순)
    Svc->>DB: 체결 저장 (69,000 × 10, T=12-08, T+2=12-10), 차액 10,000원 풀기, 감사 로그
    API-->>U: 201 {status: FILLED}

    Note over Pub, N: [2] 커밋 뒤 (@TransactionalEventListener AFTER_COMMIT)
    Pub->>R: SET price:005930 69000 (현재가)
    Pub->>K: send(key=종목코드, value=체결번호)
    K->>N: 체결번호
    N->>DB: 매수자, 매도자 체결 통보 저장 (이미 있으면 건너뜀)

    Note over U, DB: [3] T+2 결제 (SettlementService.run)
    U->>API: POST /settlements/run?date=2026-12-10
    API->>DB: 결제일 지난 미결제 체결 조회
    API->>DB: 매수자 돈 690,000 나감 + 주식 10 들어옴 / 매도자 주식 10 나감 + 돈 들어옴
```

### API

| 메서드 | 경로 | 하는 일 |
|---|---|---|
| POST | `/accounts` | 계좌 개설 |
| POST | `/accounts/{id}/deposits` | 입금 |
| POST | `/accounts/{id}/transfers-in` | 다른 증권사에서 주식 입고 (매도할 주식 만들기) |
| GET | `/accounts/{id}` | 예수금, 묶인 돈, 주문 가능 금액, 보유 종목 |
| GET | `/accounts/{id}/orders` | 주문 내역 |
| GET | `/accounts/{id}/executions` | 체결 내역 (매매일, 결제일, 결제 여부) |
| GET | `/accounts/{id}/notices` | Kafka로 받은 체결 통보 |
| GET | `/accounts/{id}/audit-logs` | 감사 로그 |
| POST | `/stocks` | 종목 등록 |
| GET | `/stocks/{symbol}/orderbook` | 호가창 (가격별 남은 수량) + 현재가 |
| POST | `/orders` | 지정가 주문. 돈이나 주식이 모자라면 400, 같은 `X-Order-Key`면 409 |
| PATCH | `/orders/{id}` | 정정 (가격 변경, 수량 감소) |
| DELETE | `/orders/{id}` | 취소. 이미 체결됐거나 취소된 주문은 409 |
| POST | `/settlements/run?date=` | 그 날짜까지 결제일이 된 체결을 결제 |

### Redis와 Kafka를 어디에 썼나

- **Redis**: 두 군데. 하나는 현재가(마지막 체결가) 캐시. 다른 하나는 중복 주문 막기인데, 앱이 응답을 못 받고 같은 주문을 다시 보내도 주문키가 같으면 두 번째는 409로 막는다. 주문이 잔고 부족으로 거절되면 키를 풀어 줘서, 입금하고 같은 키로 다시 낼 수 있다 (`sameOrderKeyTwice_secondIsRejected`, `rejectedOrder_freesItsKey`)
- **Kafka**: 체결 통보. 체결 번호를 `executions` 토픽에 보내고, 컨슈머가 받아서 매수자와 매도자 통보를 하나씩 만든다. 메시지 키를 종목 코드로 줘서 같은 종목 체결은 같은 파티션에 순서대로 쌓인다. Kafka는 같은 메시지를 두 번 줄 수 있어서, 컨슈머는 이미 통보를 만든 체결이면 건너뛴다 (`trade_sendsNoticeToBothSidesThroughKafka`)
- **감사 로그는 Kafka로 안 보냈다.** 처음엔 감사 로그도 Kafka로 보낼까 했는데, 그러면 주문은 커밋됐는데 로그는 유실되는 경우가 생긴다. 그래서 감사 로그는 주문과 같은 트랜잭션에서 DB에 쓴다. 주문이 롤백되면 로그도 같이 사라진다 (`auditLog_recordsEveryStepInOrder`)

---

## 기술 스택

| 구분 | 사용 기술 |
|---|---|
| 서버 | Java 21, Spring Boot 4.1.2 (Web MVC, Data JPA, Validation) |
| DB | PostgreSQL 17. 잠금은 JPA `@Lock(PESSIMISTIC_WRITE)` = `SELECT ... FOR UPDATE` |
| 캐시 | Redis 7 (Spring Data Redis, Lettuce) |
| 메시징 | Kafka 3.9 (Spring for Apache Kafka). 메시지는 문자열 하나(체결 번호) |
| 테스트 | JUnit 5, MockMvc, AssertJ, Awaitility, Testcontainers 2.0.5 (PostgreSQL, Redis, Kafka 컨테이너) |
| 실행 환경 | Docker Compose (PostgreSQL, Redis, Kafka KRaft 단일 노드) |
| 빌드 | Gradle 9.8.2 (wrapper 포함) |
| 자동 테스트 | GitHub Actions. main에 push할 때와 PR을 올릴 때마다 `./gradlew test`를 돌린다 |

금액은 원 단위 `long`으로 다룹니다. 원화는 소수점이 없어서 `BigDecimal`까지는 안 썼고, `가격 × 수량`은 `Math.multiplyExact`로 넘치면 예외가 나게 했습니다.

---

## 트러블슈팅 및 환경 최적화

> **문제 상황: 계좌 잠금을 지웠는데도 동시성 테스트가 통과했다**
>
> **원인 분석**: 처음 동시성 테스트는 같은 종목으로 매수 주문 10개를 동시에 넣었다. 그런데 주문을 받을 때 계좌보다 **종목 행을 먼저 잠근다**. 매칭은 종목마다 한 번에 하나만 돌아야 해서 그렇게 했는데, 그 때문에 같은 종목 주문 10개는 계좌 잠금이 없어도 이미 종목 잠금 앞에서 한 줄로 서 있었다. 계좌 잠금을 `findById`로 바꾸고 세 번 돌려 봤는데 세 번 다 통과했다. 테스트가 계좌 잠금을 하나도 확인하지 못하고 있었던 것이다.
>
> **해결 방안**: 종목을 10개 만들고 주문을 종목마다 하나씩 넣도록 테스트를 바꿨다. 이러면 종목 잠금은 서로 안 겹치고, 같은 계좌의 돈을 동시에 쓰는 것만 남는다. 다시 계좌 잠금을 지우고 돌리니 세 번 다 `expected: 5 but was: 10`으로 깨졌고, 잠금을 되돌리면 통과한다. 잠금을 테스트할 때는 "다른 잠금이 대신 막아 주고 있지 않은지"부터 봐야 한다는 걸 알게 됐다.

> **문제 상황: 동시 요청이 16개를 넘자 서버가 30초씩 멈췄다**
>
> **원인 분석**: 서버를 띄우고 주문 5,000건으로 부하를 걸어 봤다(아래 "부하 측정"). 동시 요청 8개까지는 괜찮았는데 16개부터 요청이 30초 동안 멈췄다가 `Connection is not available`로 실패했다. 멈춘 순간에 스레드 덤프를 떠 보니 커넥션 10개를 하나씩 쥔 요청 10개가 전부 `TradeExecutedPublisher.onTrade` 안에서 커넥션을 하나 더 기다리고 있었다. 체결 통보는 커밋 뒤(`AFTER_COMMIT`)에 새 트랜잭션(`REQUIRES_NEW`)을 여는데, 이 시점에는 주문 트랜잭션의 커넥션을 아직 돌려주기 전이었다. 그래서 요청 하나가 커넥션 두 개를 쓰고, 동시 요청이 커넥션 수를 넘으면 모두가 서로를 기다렸다.
>
> **해결 방안**: 통보 보내는 일을 주문 스레드가 아니라 outbox 스레드 하나(`OutboxConfig`)에 넘겼다. 주문 스레드는 커밋하고 바로 커넥션을 돌려주고, outbox 스레드는 커넥션을 하나만 쓴다. 스레드를 하나로 둔 건 체결된 순서대로 보내려고 해서다. 커넥션을 2개로 줄이고 체결 40건을 8개 스레드로 동시에 일으키는 테스트(`ConnectionPoolTest`)를 만들었는데, 고치기 전에는 3초 만에 `CannotCreateTransactionException`으로 깨지고 고친 뒤에는 통과한다. 통보가 따로 나가게 되면서, 체결 직후 현재가와 `published`를 바로 확인하던 테스트 두 개는 잠깐 기다렸다가 확인하도록 바꿨다.

> **문제 상황: 데드락이 날 것 같다고 적어 둔 곳이 짐작과 달랐다**
>
> **원인 분석**: 처음엔 매칭할 때 상대 계좌를 반대 순서로 잠가서 데드락이 날 거라고 README에 적어 뒀다. 재현해 보려고 코드를 다시 읽어 보니 매칭은 상대 계좌를 잠그지 않았다. 대신 결제(`SettlementService`)가 매도자 쪽을 **보유 주식 → 계좌** 순서로 잠그고 있었고, 매도 주문은 **계좌 → 보유 주식** 순서로 잠근다. 결제가 도는 동안 같은 매도자가 매도 주문을 내면 서로 상대가 쥔 잠금을 기다리게 된다.
>
> **해결 방안**: 결제를 돌리는 동안 매도자 8명이 매도 주문을 계속 넣는 테스트(`DeadlockTest`)를 만들었다. 고치기 전에는 100번 중 23~35번, 테스트에 남긴 30번 중에서는 14번이 `deadlock detected`로 깨졌다. 결제도 계좌를 먼저 잠그게 순서만 바꾸니 세 번 돌려 세 번 다 0번이었다. 짐작으로 적은 한계는 재현해 보기 전까지는 원인도 틀릴 수 있다는 걸 알게 됐다.

---

## 부하 측정

맥북 M2 Pro 한 대에 서버와 PostgreSQL, Redis, Kafka를 같이 띄우고 [`loadtest/LoadTest.java`](loadtest/LoadTest.java)로 쟀다(2026-12-16). 매수 계좌와 매도 계좌를 50개씩 만들고, 종목 10개에 70,000원 1주 주문을 매수와 매도로 번갈아 보낸다. 그래서 주문 둘 중 하나는 들어오자마자 체결되고 아웃박스와 Kafka 통보까지 지나간다. 주문 5,000건을 세 번씩 돌렸다(고치기 전 16개, 50개는 한 번).

| 동시 요청 | 고치기 전 | 고친 뒤 |
| --- | --- | --- |
| 1개 | 초당 약 144건, p95 12.5ms | 초당 384~438건, p95 3.3~3.9ms |
| 8개 | 초당 843~871건, p95 18ms | 초당 1,358~1,434건, p95 9.1~9.6ms |
| 16개 | 요청이 30초씩 멈췄다가 실패 | 초당 1,514~1,577건, p95 15ms |
| 50개 | 1분 동안 126건만 처리하고 그중 75건 실패 | 초당 1,489~1,616건, p95 41~52ms, 실패 0 |

고친 뒤 빨라진 건 Kafka 전송을 주문 응답에서 뺐기 때문이기도 하다. 대신 통보가 늦어졌다. outbox 스레드 하나가 한 건 보내고 Kafka 응답을 기다린 뒤 다음 건을 보내서 초당 약 125건밖에 못 보냈다.

그래서 안 나간 통보를 100건까지 한꺼번에 보내고 응답은 마지막에 모아서 기다리게 바꿨다(`TradeExecutedPublisher.publishPending`). 같은 날 같은 조건으로 동시 8개를 세 번씩 다시 쟀다.

| 동시 8개, 주문 5,000건 | 한 건씩 보낼 때 | 100건씩 묶어 보낼 때 |
| --- | --- | --- |
| 주문 처리 | 초당 1,282~1,341건, p95 9.8~10.4ms | 초당 1,097~1,245건, p95 10.7~12.6ms |
| 측정이 끝났을 때 안 나간 통보 (2,500건 중) | 1,974~1,983건 | 0건 |
| 남은 통보가 다 나갈 때까지 | 약 15초 | 0.2초 안 |

통보가 주문과 같이 나가면서 주문 처리량은 10% 안팎 줄었다. 대신 동시 50개에서도 측정이 끝나고 1.2초 안에 통보가 다 나갔다(남은 1,278~1,503건).

```bash
docker compose -p loadtest up -d
./gradlew bootJar && java -jar build/libs/stock-order-settlement-lab-0.1.0.jar
# 다른 터미널에서: 종목 수, 동시 요청 수, 주문 수, 실행 이름
java loadtest/LoadTest.java 10 8 5000 run1
sh loadtest/reset.sh   # 다음 측정 전에 표 비우기
```

---

## 그리고, 아직 안 된 것

- **결제 전 주식과 돈을 못 쓴다.** 실제 증권사는 오늘 산 주식을 결제 전에 팔 수 있고, 판 돈(D+2 예수금)으로 바로 다른 주식을 살 수 있다. 여기서는 결제가 끝나야 쓸 수 있다.
- **통보를 묶어 보내면서 주문 처리량이 줄었다.** 동시 8개 기준 10% 안팎이다. 100건 중 일부만 실패하면 실패한 행은 2초 뒤에 다시 보내는데, 그 사이 뒤의 체결이 먼저 나갈 수 있다.
- **서버를 두 대 띄우면 같은 체결 통보가 Kafka로 두 번 나간다.** 전송기 둘이 `publishPending()`을 동시에 부르게 하고 안 나간 통보를 1건씩 100번 보내 보니 100번 모두 두 번씩 나갔다(맥북 M2 Pro, 세 번 돌려 세 번 다, 2026-12-29, `DuplicateNoticeTest`). 안 나간 행을 읽을 때 잠그지 않아서 둘 다 같은 행을 읽는다. 일부러 동시에 부른 값이라 실제로 이만큼 자주 겹친다는 뜻은 아니다. 컨슈머가 이미 만든 통보는 건너뛰어서 고객 통보는 한 번씩만 생겼다. 아직 고치지 않았다.
- **데드락이 나면 다시 시도하지 않는다.** 결제와 매도 주문 사이의 데드락은 잠금 순서를 맞춰 없앴지만, 다른 곳에서 데드락이 나면 PostgreSQL이 하나를 끊고 그 요청은 그대로 실패한다.
- 영업일 계산은 주말만 건너뛰고 공휴일은 모른다.
- 수수료, 증권거래세, 호가 단위, 상하한가, 시장가 주문이 없다.
- 결제는 `date`를 직접 넣어서 돌리는 API다. 실제라면 매일 정해진 시간에 배치로 돌아야 한다.
- 스키마는 `ddl-auto: update`로 만든다. 실제라면 Flyway 같은 마이그레이션 도구로 관리해야 한다.

---

## 실행 가이드 (Quick Start)

사전 조건: JDK 21 이상, Docker. Gradle은 wrapper가 있어서 따로 설치 안 해도 됩니다.

```bash
# 테스트 (PostgreSQL, Redis, Kafka 컨테이너를 알아서 띄우고 내린다)
./gradlew test
```

같은 명령을 GitHub Actions에서도 돌립니다. main에 push하거나 PR을 올리면 [`.github/workflows/test.yml`](.github/workflows/test.yml)이 GitHub가 빌려주는 Ubuntu 서버에서 테스트를 돌리고, 맨 위의 JUnit tests 배지에 main의 마지막 결과가 나옵니다.

```bash
# 1. 인프라
docker compose up -d

# 2. 서버
./gradlew bootRun
```

```bash
# 3. 종목, 계좌 두 개, 입금, 입고
curl -X POST localhost:8080/stocks -H 'Content-Type: application/json' -d '{"symbol":"005930","name":"삼성전자"}'
curl -X POST localhost:8080/accounts -H 'Content-Type: application/json' -d '{"ownerName":"alice"}'
curl -X POST localhost:8080/accounts -H 'Content-Type: application/json' -d '{"ownerName":"bob"}'
curl -X POST localhost:8080/accounts/1/deposits -H 'Content-Type: application/json' -d '{"amount":1000000}'
curl -X POST localhost:8080/accounts/2/transfers-in -H 'Content-Type: application/json' -d '{"symbol":"005930","quantity":10}'

# 4. 돈이 모자라는 주문
curl -X POST localhost:8080/orders -H 'Content-Type: application/json' \
  -d '{"accountId":1,"symbol":"005930","side":"BUY","price":80000,"quantity":20}'
# {"error":"not enough cash: available=1000000, required=1600000"}

# 5. bob 이 69,000원에 팔고, alice 가 70,000원에 산다 → 69,000원에 체결
curl -X POST localhost:8080/orders -H 'Content-Type: application/json' \
  -d '{"accountId":2,"symbol":"005930","side":"SELL","price":69000,"quantity":10}'
curl -X POST localhost:8080/orders -H 'Content-Type: application/json' -H 'X-Order-Key: k1' \
  -d '{"accountId":1,"symbol":"005930","side":"BUY","price":70000,"quantity":10}'
# 같은 주문키로 한 번 더 → {"error":"duplicate order key"}

curl localhost:8080/accounts/1
# {"cash":1000000,"cashOnHold":690000,"availableCash":310000,"holdings":[]}
curl localhost:8080/accounts/2/notices
# [{"message":"매도 체결 005930 10주 @ 69000원", ...}]

# 6. 결제일(T+2)에 결제
curl -X POST 'localhost:8080/settlements/run?date=2026-12-10'
# {"date":"2026-12-10","settledCount":1,"settledAmount":690000}
curl localhost:8080/accounts/1
# {"cash":310000,"cashOnHold":0,"availableCash":310000,"holdings":[{"symbol":"005930","quantity":10,...}]}
```

위 출력은 2026-12-08(화)에 실제로 돌린 값입니다. 결제일은 서버가 돈 날짜 기준이라 다른 날 돌리면 `date`를 체결 내역(`/accounts/1/executions`)의 `settlementDate`로 바꿔 넣으면 됩니다.

---

## 파일 구조

```
src/main/java/lab/stock
├── StockOrderApplication.java     # 시작점, 매매일을 정하는 Clock
├── account/                       # 계좌, 보유 종목, 입금, 입고
├── stock/                         # 종목 등록, 호가창 조회
├── order/                         # 주문, 매칭, 정정, 취소, 주문키(Redis)
├── execution/                     # 체결, 아웃박스, outbox 스레드가 Redis·Kafka 발행, 체결 통보 컨슈머
├── settlement/                    # T+2 영업일 계산, 결제
├── audit/                         # 감사 로그
└── web/                           # 400/404/409 응답
src/test/java/lab/stock
├── TestInfra.java                 # Testcontainers, 날짜 고정 Clock (2026-12-08)
├── OrderFlowTest.java             # 23개
├── ConnectionPoolTest.java        # 1개, 커넥션 2개로 체결 40건 동시에
├── DeadlockTest.java              # 1개, 결제 중에 같은 매도자가 매도 주문
├── DuplicateNoticeTest.java       # 1개, 전송기 둘이 같은 통보를 동시에 보내기
└── BusinessDaysTest.java          # 2개
loadtest/                          # 부하 측정 (LoadTest.java, reset.sh)
.github/workflows/test.yml         # main push와 PR마다 ./gradlew test
docker-compose.yml
```

## 배운 것 & 다음

- 매수 주문을 넣는 순간 돈이 빠져나가는 줄 알았는데, 실제로는 "묶어 두기"와 "빠져나가기"가 이틀 차이로 따로 일어난다. 그래서 계좌에 숫자가 두 개(`cash`, `cashOnHold`) 필요했다.
- 잠금은 "어디에 거는지"만큼 "어떤 순서로 거는지"가 중요했다. 순서 때문에 테스트가 거짓으로 통과했고, 결제와 주문이 순서를 다르게 잡아서 데드락이 났다.
- 테스트는 다 통과했는데 부하를 걸자 처음 보는 문제가 나왔다. 커밋 뒤에 도는 코드도 아직 원래 트랜잭션의 커넥션을 쥐고 있다는 건 스레드 덤프를 보고서야 알았다.
- 다음에는 결제 전 매도(D+2 예수금)를 넣어 보고 싶다.

*이 저장소는 공부하면서 만든 것이라 틀린 부분이 있을 수 있습니다.*

---
---

# Building a stock order, matching and settlement backend with Spring (English)

Almost all of my recent repos were about stablecoins. I kept adding stages to [KRWS](https://github.com/Andrewpark-hub/krw-stablecoin-lab) and wrote a paper on freeze powers, so for two months I only touched Solidity. I wanted to try something different. I want to work in securities IT, but I had never coded the most basic part of a brokerage: an order comes in, gets matched, and money and shares change hands. So this time there is no blockchain. It is **order entry, order book matching, modify and cancel, and T+2 settlement** in Spring Boot. PostgreSQL is the database, Redis holds the last price and blocks duplicate orders, Kafka carries trade notices, and the tests run all three as real Docker containers with Testcontainers. 28 JUnit tests pass.

> ⚠️ **Learning project.** There is no login, so anyone can trade from any account. No fees, no taxes, no tick sizes, no price limits, no market orders. Not production code.

## Key points

1. **Buying power is cash minus held cash, checked one at a time.** A buy order holds `price × quantity`, a sell order holds the shares. The account row is locked with `SELECT ... FOR UPDATE`. With 500,000 KRW, ten concurrent 100,000 KRW buy orders give exactly 5 accepted. When I replaced the lock with a plain `findById`, all 10 were accepted in three out of three runs.
2. **Price priority, then time priority. The trade price is the resting order's price.** A buy at 70,000 against a resting sell at 69,000 trades at 69,000, and the extra 10,000 held is released right away. Orders from the same account are never matched with each other.
3. **Matching and settlement are separate.** Each trade stores its trade date and settlement date (T+2, weekends skipped). Only `POST /settlements/run?date=` actually moves cash and shares. Running it on T+1 changes nothing, and running it twice does not settle twice. Changing a price loses time priority; reducing quantity keeps it.

## Troubleshooting

> **The concurrency test still passed after I removed the account lock.** The first version sent ten buy orders for the same stock. Orders lock the stock row before the account row, so those ten orders were already queued behind the stock lock. I changed the test to use ten different stocks, one order each. Now removing the account lock fails with `expected: 5 but was: 10`.

> **The server froze for 30 seconds once more than 16 requests came in at once.** A thread dump showed ten requests, each holding one of the ten pool connections, all waiting for a second connection inside `TradeExecutedPublisher.onTrade`. That listener runs after commit and opens a `REQUIRES_NEW` transaction while the order transaction has not returned its connection yet. I moved publishing to a single outbox thread (`OutboxConfig`), so the request thread returns its connection right after commit. `ConnectionPoolTest` shrinks the pool to 2 connections and fires 40 trades from 8 threads; it fails with `CannotCreateTransactionException` before the fix and passes after.

> **The deadlock I had guessed at was somewhere else.** I had written that matching might lock the counterparty account in the wrong order, but matching never locks the counterparty. Settlement locked the seller's holding before the account, while a sell order locks the account before the holding. `DeadlockTest` keeps placing sell orders while settlement runs; before the fix 14 of 30 rounds failed with `deadlock detected` (23-35 of 100 in longer runs). Locking the account first in settlement brought it to 0 in three runs.

## Load test

One M2 Pro laptop running the server, PostgreSQL, Redis and Kafka, 5,000 one-share orders over 10 stocks, half of them trading immediately, three runs each (`loadtest/LoadTest.java`, 2026-12-16).

| Concurrent requests | Before the fix | After the fix |
| --- | --- | --- |
| 8 | 843-871 orders/s, p95 18 ms | 1,358-1,434 orders/s, p95 9.1-9.6 ms |
| 16 | froze for 30 s, then failed | 1,514-1,577 orders/s, p95 15 ms |
| 50 | 126 orders in one minute | 1,489-1,616 orders/s, p95 41-52 ms, 0 failures |

Part of the speedup comes from taking the Kafka send out of the request. The cost was that notices lagged: the outbox thread sent one row, waited for Kafka, then sent the next, about 125 per second. It now sends up to 100 pending rows at once and waits for the acks at the end. Measured again the same day at 8 concurrent requests: orders went from 1,282-1,341/s to 1,097-1,245/s, but unsent notices at the end of the run went from about 1,980 of 2,500 (15 s to drain) to 0.

## Not done yet

- Shares bought today cannot be sold before settlement, and sale proceeds cannot be reused before settlement (real brokers allow both).
- Batching notices costs about 10% of order throughput. If part of a batch fails, those rows are retried 2 seconds later and a later trade may go out first.
- With two servers, the same trade notice goes to Kafka twice. When two senders call `publishPending()` at the same moment with one unsent notice, it was sent twice in 100 of 100 rounds, in three out of three runs (M2 Pro laptop, 2026-12-29, `DuplicateNoticeTest`). Neither sender locks the row it reads. The calls are timed to overlap on purpose, so this is not how often it would happen in practice. The consumer skips notices it already made, so each customer still got one. Not fixed yet.
- A deadlock anywhere else is not retried; PostgreSQL aborts one request and it fails.
- Weekends only, no public holidays. Schema comes from `ddl-auto: update`, no migrations.

## Quick start

```bash
./gradlew test            # starts PostgreSQL, Redis and Kafka containers by itself
docker compose up -d
./gradlew bootRun
```

GitHub Actions runs the same `./gradlew test` on every push to main and on every pull request (`.github/workflows/test.yml`). The JUnit tests badge at the top shows the latest result on main.

The curl walkthrough with real outputs is in the Korean section above.

*Written while learning, so there may be mistakes.*
