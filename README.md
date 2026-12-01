# sellermap-showcase

셀러맵(프로필 링크 하나로 스토어를 열고 인스타그램 DM 자동화로 판매하는 E-Commerce SaaS) 백엔드에서 정기결제, DM 통계, 인앱결제, API 인가를 맡으며 내린 판단 네 가지를, 혼자서 빌드되고 테스트되는 작은 프로젝트로 다시 구성한 저장소입니다.

운영 저장소의 사본이 아닙니다. 판단이 담긴 부분만 남기고 주변은 최소한의 대역으로 바꿨습니다.

```bash
./gradlew test
```

JDK 17이 필요합니다. 외부 서비스 없이 H2 메모리 DB로 213개 테스트가 돕니다.

## 패키지 구조

패키지는 운영 저장소와 같은 자리에 두었습니다. 도메인(`payment`, `instagram`, `auth`, `user`) 아래에 계층(`controller` · `service` · `ledger` · `entity` · `repo`)을 둡니다. 아래 경로는 모두 `sellermap.showcase` 기준입니다.

| 패키지 | 담은 것 |
|---|---|
| `payment.ledger` | 결제 원장. 주문(`PaymentOrder` · `SubscriptionIntent`), 예약 · 청구권(`SubscriptionOrders`), 반영(`SubscriptionPostings`), 확정(`PaymentFinalizer`) |
| `payment.service` | 갱신 한 건의 흐름(`SubscriptionPaymentService`), 격리 예외, 결제 대행사 경계(`BillingGateway`) |
| `payment.util` | 거절 사유 분류(`RenewalDeclineClassifier`) |
| `payment.entity` · `payment.repo` | 구독 결제 내역 |
| `payment.iap` | 앱 구매 검증(`IapVerifyService`). 경계 검사 · 서명 검증 · 재조회 · 원장 반영 · 응답 |
| `payment.iap.apple` | Apple 서명 검증기 · 서버 API 경계, 재조회한 사실을 원장 입력으로 옮기는 매핑 |
| `payment.iap.ledger` | 인앱결제 원장. 귀속 판정 · 지급표 · 계보 · 웹 구독 칸 투영 |
| `payment.iap.web` | 웹 구독 시작 차단(`StoreSubscriptionGuard`) |
| `payment.iap.account` | 구매 전에 발급하는 계정 토큰 |
| `config.batch` | 정기결제 갱신 배치 |
| `common.slack` | 배치 요약 알림 |
| `instagram.document` · `instagram.repo` · `instagram.service` | DM 이벤트, 일별 집계, 시간대 보정 |
| `auth.presentation.guard` | API 등급 선언 · 인가 가드 |
| `user` · `design` · `instagram` · `payment` 의 `controller` | 가드를 돌려 보기 위한 예시 컨트롤러 |

## 읽는 순서

코드를 처음 보신다면 **5분** 표시 세 줄부터 보시면 됩니다. 각 판단의 배경은 아래 절에 있습니다.

| 판단 | 볼 곳 | 여기서 볼 점 | 증명하는 테스트 |
|---|---|---|---|
| **5분** 카드 사유가 확정될 때만 강등 | [RenewalDeclineClassifier L95–118](src/main/java/sellermap/showcase/payment/util/RenewalDeclineClassifier.java#L95-L118) | 모르는 문구와 빈 값은 false, 곧 격리. 가맹점 사유를 카드 문구보다 먼저 거른다(L107) | [RenewalIdempotencyIntegrationTest L162](src/test/java/sellermap/showcase/payment/service/RenewalIdempotencyIntegrationTest.java#L162-L163) |
| **5분** 강등은 두 길뿐, 나머지는 격리 | [SubscriptionPaymentService L89–134](src/main/java/sellermap/showcase/payment/service/SubscriptionPaymentService.java#L89-L134) | 예약 → 청구권 → 청구 → 거절 처리 → 확정. 청구 응답이 성공이어도 확정은 조회로 한다(L123). 확정되지 않은 실패는 모두 예외(L129) | [RenewalIdempotencyIntegrationTest L120](src/test/java/sellermap/showcase/payment/service/RenewalIdempotencyIntegrationTest.java#L120-L121) |
| 같은 만료일은 한 번만 청구 | [SubscriptionOrders L207–254](src/main/java/sellermap/showcase/payment/ledger/SubscriptionOrders.java#L207-L254) | 사용자 행 잠금 안에서 주문 하나(`renewal_{사용자}_{만료일}`)의 청구권을 한 실행에만 준다. 보낸 날에는 다시 보내지 않는다(L219) | [RenewalIdempotencyIntegrationTest L84](src/test/java/sellermap/showcase/payment/service/RenewalIdempotencyIntegrationTest.java#L84-L85) |
| 연속 격리 5건이면 멈춘다 | [SubscriptionRenewalBatch L88–128](src/main/java/sellermap/showcase/config/batch/SubscriptionRenewalBatch.java#L88-L128) | 한 사용자의 예외는 격리. 빌링키 없음과 반복 격리는 서킷에 세지 않는다(L105–112) | [SubscriptionRenewalBatchTest L121](src/test/java/sellermap/showcase/config/batch/SubscriptionRenewalBatchTest.java#L121-L122) |
| 통계는 조회가 아니라 저장값을 고친다 | [MongoDateWriter L24–26](src/main/java/sellermap/showcase/instagram/repo/MongoDateWriter.java#L24-L26)<br>[DmEventTimeBackfill L20–22](src/main/java/sellermap/showcase/instagram/service/DmEventTimeBackfill.java#L20-L22) | 시간대 없는 KST 값의 저장 시점은 JVM 기본 시간대가 정한다. 9시간 보정값이 KST JVM 저장값과 같다 | [DmDailyStatsTimeZoneTest L69](src/test/java/sellermap/showcase/instagram/repo/DmDailyStatsTimeZoneTest.java#L69-L72) |
| **5분** 지급은 한 번만 | [IapLedger L93–166](src/main/java/sellermap/showcase/payment/iap/ledger/IapLedger.java#L93-L166) | 잠금 밖에서 정한 소유자의 행을 잠그고 다시 판정해 같을 때만 지급표로 간다(L96–107). 먼저 온 쪽만 GRANTED, 나중 쪽은 ALREADY_GRANTED | [IapLedgerIntegrationTest L106](src/test/java/sellermap/showcase/payment/iap/ledger/IapLedgerIntegrationTest.java#L106-L107) |
| 스토어 구독 중 웹 구독 차단 | [StoreSubscriptionGuard L91–106](src/main/java/sellermap/showcase/payment/iap/web/StoreSubscriptionGuard.java#L91-L106) | 권한 있음은 활성, 권한이 끝나도 스토어 재시도 중이면 막는다. 종료 시각이 지나면 알림이 없어도 풀린다 | [StoreSubscriptionGuardTest L65](src/test/java/sellermap/showcase/payment/iap/web/StoreSubscriptionGuardTest.java#L65-L68) |
| 막기 전에 먼저 본다 | [ApiGradeRegistry L139–172](src/main/java/sellermap/showcase/auth/presentation/guard/ApiGradeRegistry.java#L139-L172)<br>[AuthGuardInterceptor L114–130](src/main/java/sellermap/showcase/auth/presentation/guard/AuthGuardInterceptor.java#L114-L130) | 위반은 항상 기록하고 막을지는 그룹별 모드가 정한다. 선언이 없으면 골든 테스트가 깬다 | [EndpointClassificationTest L41](src/test/java/sellermap/showcase/auth/presentation/guard/EndpointClassificationTest.java#L41-L42) |

## 1. 모르는 실패는 강등하지 않고 격리한다

`payment.ledger` · `payment.service` · `payment.util` · `config.batch`

정기결제 갱신의 처음 정책은 "1회 실패 즉시 강등"이었습니다. 그런데 운영 채널에서 가맹점 설정 오류(`[1208][실시간빌링실패|미등록 가맹점]`)가 카드사 거절과 같은 오류 유형으로 내려오는 것을 확인했습니다. 그대로였다면 설정 하나가 틀린 날 자동갱신 사용자 전원이 강등됩니다.

그래서 강등하는 길을 둘로 줄였습니다.

- 자동갱신이 꺼져 있다
- 거절 사유가 카드 측으로 **확정**됐다 (허용 목록에 있는 코드·문구)

나머지 실패는 전부 격리합니다. 구독은 그대로 두고 다음 실행에서 같은 결제 ID로 다시 시도합니다.

갱신 한 건은 운영 코드와 같은 순서로 원장을 거칩니다.

1. **예약** (`SubscriptionOrders.reserveRenewal`) 사용자 행을 잠그고 주문을 만든다. 앞선 실행이 남긴 미결 주문이 있으면 새로 만들지 않고 그 주문을 이어간다.
2. **청구권** (`SubscriptionOrders.claim`) 겹쳐 돈 실행 중 한 곳만 대행사에 보낼 수 있다. 보낸 날에는 다시 보내지 않는다.
3. **청구** 대행사 응답을 받는다. 응답을 못 받으면 `TIMEOUT`으로 남긴다.
4. **거절 처리** (`SubscriptionPostings.declineOrIsolate`) 카드 사유면 강등, 아니면 주문만 재시도 대기로 둔다.
5. **확정** (`PaymentFinalizer.finalizeSubscription`) 대행사를 조회해 결제가 확인될 때만 기간을 늘린다. 청구 응답을 믿지 않으므로, 응답을 잃은 실행과 청구권을 못 받은 실행도 같은 길로 확정한다.

웹 첫 구독(`SubscriptionPaymentService.registerSubscription`)도 같은 원장을 탑니다. 예약 대신 `SubscriptionOrders.first`가 첫 주문을 만들거나 결과를 기다리던 주문을 이어가고, 카드 빌링키를 묶은 뒤 2~5단계를 그대로 거칩니다. 금액은 서버가 상품으로 정하고, 응답을 잃은 첫 결제도 같은 요청을 다시 보내면 다시 청구하지 않고 조회로 확정합니다. 확정되면 그 빌링키로 다음 갱신을 잇습니다.

| 파일 | 역할 |
|---|---|
| `RenewalDeclineClassifier` | 거절 문구가 카드 사유인지 판정. 모르는 문구와 빈 값은 false(격리) |
| `SubscriptionPaymentService` | 웹 첫 구독(`registerSubscription`)과 사용자 한 명의 갱신을 위 순서로 이끈다. 갱신의 강등은 정상 반환, 격리는 예외 |
| `SubscriptionOrders` | 원장. 예약·청구권·재시도 허용을 사용자 행을 잠근 독립 트랜잭션으로 처리 |
| `PaymentOrder` · `SubscriptionIntent` | 주문 상태(PREPARED → UNKNOWN → FINALIZED · DECLINED · RETRYABLE)와 주문이 사는 것(빌링키, 보낸 날) |
| `SubscriptionPostings` | 주문의 결과를 구독에 반영. 확정과 카드 거절 강등을 한 번만 기록 |
| `PaymentFinalizer` | 결제 확정의 유일한 입구. 조회만 하고 청구하지 않는다 |
| `SubscriptionRenewalBatch` | 한 사용자의 예외가 나머지를 막지 않게 하고, 연속 격리 5건이면 멈춤 |

서킷브레이커는 두 가지 격리를 세지 않습니다. 빌링키 없음은 결제 대행사를 부르기 전에 걸러지므로 장애 신호가 아닙니다. 만료 후 여러 날 지난 반복 격리를 세면, id 앞쪽에 몰린 영구 격리 사용자 때문에 매일 같은 자리에서 멈춰 뒤 사용자가 영영 처리되지 않습니다.

테스트: `RenewalDeclineClassifierTest`(97), `SubscriptionRenewalBatchTest`(14), `RenewalIdempotencyIntegrationTest`(10, 두 실행이 겹치는 경우, 응답을 잃은 결제, 대행사에 닿지 않은 청구의 다음 날 재전송 포함).

## 2. 통계는 조회가 아니라 저장값을 고친다

`instagram.repo` · `instagram.service` · `instagram.document`

셀러 문의로 DM 발송·버튼 클릭 통계가 실제보다 하루 뒤 날짜로 집계되는 것을 확인했습니다. 일별 집계 쿼리는 저장된 시점을 KST 날짜로 바꿔 셉니다. 문제는 쿼리가 아니라 저장값이었습니다.

- 이벤트 시각은 시간대 정보가 없는 KST 시각(`LocalDateTime`)으로 만듭니다.
- MongoDB Date에는 시간대 칸이 없고, Spring은 이 값을 JVM 기본 시간대 기준으로 시점에 바꿔 씁니다.
- UTC로 돌던 서버는 KST 15:00을 `15:00Z`로 저장했고, 조회할 때 KST 변환이 한 번 더 걸려 KST 15시 이후 이벤트가 다음 날로 넘어갔습니다.

조회 쪽에서 9시간을 빼는 길도 있었지만, 그러면 저장값은 틀린 채로 남고 이 컬렉션을 읽는 모든 쿼리가 보정 규칙을 알아야 합니다. 그래서 필드 타입과 쿼리는 두고 저장할 때의 변환 기준을 KST로 고정했고(`JvmTimeZone.pinToKst`), 수정 전에 쌓인 문서는 9시간을 빼서 실제 시점으로 되돌렸습니다.

| 파일 | 역할 |
|---|---|
| `MongoDateWriter` | Spring Data MongoDB의 `LocalDateTime` → Date 변환 대역. 변환 기준을 인자로 받아 두 경우를 비교 |
| `DmDailyStats` | 운영 쿼리의 그룹 키(`$dateToString`, `timezone: 'Asia/Seoul'`)를 옮긴 일별 집계 |
| `JvmTimeZone` | 수정. 애플리케이션 시작 전에 JVM 기본 시간대를 KST로 고정 |
| `DmEventTimeBackfill` | 보정 규칙. UTC JVM이 쓴 값에서 9시간을 빼면 KST JVM이 썼을 값과 같다 |

테스트: `DmDailyStatsTimeZoneTest`(11, 14:59와 15:00 경계, 보정 전후 일별 집계 포함).

## 3. 어느 쪽이 먼저 와도 지급은 한 번 (출시 전)

`payment.iap` · `payment.iap.apple` · `payment.iap.ledger` · `payment.iap.web` · `payment.iap.account`

앱 출시 전이라 실결제로는 검증하지 못했습니다. 근거는 샌드박스와 아래 통합 · 단위 테스트까지입니다.

인앱 결제는 앱이 보낸 구매 응답과 스토어가 보낸 서버 알림이 같은 거래를 서로 다른 시점에 들고 옵니다. 순서는 보장되지 않고 둘 다 재전송됩니다.

`IapLedger.apply`는 두 경로가 함께 쓰는 유일한 입구입니다. 운영 코드와 같은 순서로 네 단계를 거칩니다.

1. **귀속** (`IapAttribution`) 누구의 거래인지는 로그인 계정이 아니라 구매 전에 서버가 발급한 계정 토큰으로 정합니다. 토큰을 모르거나, 탈퇴로 끊겼거나, 계보의 기존 소유자와 다르면 누구에게도 지급하지 않고 격리(`QUARANTINED`)합니다. 앱의 구매 검증 요청자는 비교만 하고, 다르면 `ACCOUNT_MISMATCH`입니다.
2. **지급표** (`IapLedger.applyTable`) 정한 소유자의 행을 잠근 뒤 다시 판정해, 잠금 밖 판정과 같을 때만 거래 행의 상태로 갑니다. 먼저 온 쪽이 `PENDING → GRANTED`로 지급하고, 나중 온 쪽은 `ALREADY_GRANTED`를 받습니다. 환불은 `REVOKED`, Apple 환불 취소는 지급을 되살립니다.
3. **계보** (`IapLineages`) 권한은 거래가 아니라 구독 계보(Apple originalTransactionId)의 현재 상태가 정합니다. 스토어 상태로 덮을 뿐 기간을 더하지 않고, 먼저 서명된 옛 상태는 무시합니다. 상태 조회에 실패하면 검증된 거래의 만료까지만 임시 권한을 줍니다.
4. **투영** (`IapEntitlementProjector`) 계보 권한을 웹 구독과 같은 칸에 씁니다. 칸이 웹 정기결제 소유면 덮지 않습니다.

### 앱 구매 검증

`POST /payment/iap/transactions/verify`는 앱이 받은 StoreKit 거래(JWS)를 서버가 확인하는 곳입니다. `IapVerifyService`는 앱이 보낸 값을 그대로 믿지 않고, Apple에 다시 물은 사실만 원장에 넘깁니다. 운영 코드와 같은 순서입니다.

1. **경계 검사.** 파싱하기 전에 원문에서 증빙이 정확히 하나인지, 길이 상한을 넘지 않는지 봅니다. 빈 문자열을 곁들인 "둘 다" 요청이 조용히 한쪽으로 처리되지 않게 합니다. 모르는 키(가격 · userId)는 엄격 파싱이 400으로 거부합니다. 여기까지 Apple 호출은 0번입니다.
2. **서명 검증.** 무효면 422 `IAP_PROOF_INVALID`로 끝나고 재조회하지 않습니다.
3. **재조회.** 요청 하나에 시간 예산 하나(`IapCallBudget`)를 열고, 거래 조회와 구독 상태 조회가 그 예산을 나눠 씁니다. 회수 여부는 앱이 보낸 JWS가 아니라 재조회한 거래로 정합니다. Apple이 거래를 아직 모르면 원장을 건드리지 않고 200 `pending`을 줍니다. 다른 거래나 다른 환경을 돌려주면 확정하지 않습니다(500, 재시도 가능). 상태 조회가 실패해도 거래 사실로 진행합니다.
4. **원장 반영.** `IapLedger.applyApple` → `apply`로 들어갑니다. 요청자는 비교에만 쓰입니다.
5. **응답.** 커밋된 결과를 `IapResultRenderer` 한 곳에서 응답으로 바꿉니다. 앱은 지급 · 회수가 확정된 결과(`finalization=finish_apple`)에서만 StoreKit 거래를 finish합니다. 귀속하지 못한 거래는 상대의 존재를 드러내지 않도록 `account_mismatch`로만 보입니다.

Apple 호출 동안 DB 트랜잭션을 잡지 않습니다. 호출자 트랜잭션 안에서 부르면 거부합니다. 검증 스위치(`iap.verification.apple.enabled`)는 기본이 꺼짐이고, 꺼져 있거나 Apple 설정이 비어 있으면 503 `IAP_UNAVAILABLE`입니다. 로그에는 JWS · 계정 토큰 · 거래 ID를 남기지 않습니다.

| 결과 | HTTP | 원장 |
|---|---|---|
| 증빙 0개 · 2개 · 모양 틀림 · 모르는 키 | 400 `INVALID_REQUEST` | 닿지 않음 |
| 구매 검증 경로가 없는 store(Google) | 422 `IAP_STORE_NOT_SUPPORTED` | 닿지 않음 |
| 스위치 꺼짐 · 설정 불완전 | 503 `IAP_UNAVAILABLE` | 닿지 않음 |
| 서명 무효 | 422 `IAP_PROOF_INVALID` | 닿지 않음 |
| Apple이 거래를 아직 모름 | 200 `pending` | 닿지 않음 |
| Apple 일시 장애 · 거절 · 다른 거래 응답 | 500 `IAP_PROVIDER_UNAVAILABLE` | 닿지 않음 |
| 그 밖 | 200 `granted` · `already_granted` · `revoked` · `rejected` · `account_mismatch` | 반영 |

웹 결제와 같은 구독 칸을 쓰므로, 스토어 구독이 있는 동안 웹 구독이 시작되면 같은 기간을 두 곳에서 청구하게 됩니다. `StoreSubscriptionGuard.webStartBlock`이 웹 경로의 유일한 판정입니다.

- 스토어 구독이 지금 권한을 쥐고 있다(자동갱신을 끈 구독도 만료 전까지 포함) → 막음
- 권한은 끝났지만 스토어가 결제를 재시도하는 중이다 → 막음. 재시도가 성공하는 순간 이중 청구가 되기 때문
- 스토어 구독 행이 없어도 앱 구매가 끝나지 않았다(결제 시트 · 서버 검증 전 창) → 막음
- 만료 · 회수 · 재시도 기한이 지났다 → 허용. 만료 알림이 누락돼도 기록된 종료 시각이 지나면 풀린다

| 파일 | 역할 |
|---|---|
| `IapVerifyService` · `IapController` | 앱 구매 검증. 경계 검사 → 서명 검증 → 예산 안 재조회 → 원장 → 응답 |
| `AppleVerifiers` · `AppleApiClients` | Apple 서명 검증과 서버 API의 경계. 이 저장소의 기본 빈은 비활성이다 |
| `AppleLineageMapping` · `AppleTransactionFact` | Apple 구독 상태 → 계보 상태(순수 함수), 재조회한 거래 → 원장 입력 |
| `IapResultRenderer` | 원장 결과 → 응답. 렌더링은 이 한 곳 |
| `IapLedger` | 두 경로의 유일한 입구. 귀속 → 잠금 → 재판정 → 지급표 |
| `IapAttribution` | 귀속 판정(순수 함수). 계정 토큰과 계보 소유자로 정하고, 요청자는 비교만 한다 |
| `IapPurchaseFact` · `IapLineageState` | 스토어 API로 다시 확인한 거래 사실과 그 계보의 현재 상태 |
| `IapTransaction` | 거래 한 건의 상태(PENDING · QUARANTINED · GRANTED · REVOKED · REJECTED). 소유자는 한 번만 정해진다 |
| `IapLineage` · `IapLineages` | 구독 계보와 그 동기화. 소유자 고정, 옛 상태 무시, 임시 권한 |
| `IapLineageValidity` | 권한 있음 · 재시도 중의 단일 정의. 투영과 웹 구독 차단이 같이 쓴다 |
| `IapEntitlementProjector` · `WebSubscriptionOwnership` | 계보 권한을 웹 구독 칸에 투영. 웹이 소유한 칸은 덮지 않는다 |
| `StoreSubscriptionGuard` · `StoreLineage` | 웹 구독 시작을 막는 사유와 웹 정기결제 원장과 만나는 곳(스토어 구독자 판정, 강등 · 확정 직후 처리) |

### 웹 정기결제와 만나는 곳

구독 칸은 하나입니다. 칸이 스토어 구독의 투영이면(`IapPremiumSlot` 행이 있으면) 웹 정기결제 원장은 그 사용자를 PortOne으로 청구 · 강등 · 격리하지 않습니다. 운영 코드와 같이 이 판정은 모두 `StoreSubscriptionGuard`를 거칩니다.

| 시점 | 하는 일 | 코드 |
|---|---|---|
| 갱신 예약 | 스토어 구독자면 새 주문을 만들지 않는다. 보낸 적 없는 미결 주문은 닫고, 이미 보낸 주문은 청구하지 않고 조회로 확정하거나 닫는다 | `SubscriptionOrders.reserveRenewal` · `storeManagedRenewal`, `SubscriptionPaymentService.reconcileStoreManaged` |
| 청구 직전 | 예약 뒤에 스토어 구독이 칸을 가져갔으면 주문을 닫고 청구하지 않는다 | `SubscriptionOrders.claim` |
| 웹 강등 직후 | 스토어 권한이 남아 있으면 그 권한이 칸을 이어받는다. 기간을 더하지 않는다 | `StoreSubscriptionGuard.afterWebDowngrade` |
| 웹 확정 직후 | 칸이 다시 웹 소유가 되므로 슬롯을 지운다. 스토어도 권한을 쥐고 있으면 이중 청구 경보를 남긴다 | `StoreSubscriptionGuard.afterWebPosting` |
| 웹 첫 구독 주문 생성 · 재사용 | 스토어 구독이 권한을 쥐었거나 재시도 중이면 시작하지 않는다(409). 결과를 기다리던 첫 주문을 이어갈 때도 다시 확인하고, 막히면 돈이 오갈 수 없었던 주문만 닫는다 | `SubscriptionOrders.first` → `StoreSubscriptionGuard.webStartBlock` |
| 웹 첫 구독 청구 직전 | 주문을 만든 뒤 스토어 구독이 생겼으면 청구하지 않고 주문을 닫는다(닫은 결과는 남기고 409) | `SubscriptionOrders.claim` |

여기 옮기지 않은 것: Apple 라이브러리로 만든 서명 검증기 · 서버 API 클라이언트 구현(인터페이스와 테스트 대역만 있다), Google 구매 검증(`GoogleVerifyFlow`)과 Google Play API 호출, 구매 의도(intent) 연결과 구매 경로(origin) 구분, 검증 지표 · 운영 알림, 씨앗(소모성) 상품 · 구독 결제 내역 · 매출 이벤트, Google 교체 구매(linked token) 체인, 스토어 알림 수신(Outbox에 먼저 쓰고 처리 뒤 ack, Google 알림의 Pub/Sub OIDC 토큰 검증), Google 정기 대조. 운영 저장소에 있고, 이 저장소는 그 결과로 만들어진 사실을 판정하는 부분만 담았습니다.

테스트: `IapLedgerIntegrationTest`(14, 동시 도착 6건 중 지급 1건, 토큰 귀속 · 격리, 환불 취소, 늦게 온 옛 상태, 임시 권한, 웹 소유 칸 포함), `StoreSubscriptionGuardTest`(12, 만료 알림 누락 · 재시도 기한 경계 포함), `WebStoreBoundaryIntegrationTest`(5, 스토어 구독자 갱신 제외 · 청구 직전 닫기 · 강등 인계 · 보낸 주문 확정 · 없는 주문 닫기), `SubscriptionCheckoutIntegrationTest`(9, 웹 첫 결제 확정과 갱신 연결 · 응답 유실 후 재요청 확정 · 카드 거절 · 스토어 구독 409 · 청구 직전 닫기 · HTTP 403/409), `IapVerifyIntegrationTest`(16, 경계 검사 14종에서 Apple 호출 0 · 서명 무효 · 미조회 pending · 재조회 장애 시 원장 무변경 · 다른 거래 응답 · 재조회로 정하는 회수 · 상태 조회 실패 시 지급 · account_mismatch · 샌드박스 거절 · 호출자 트랜잭션 거부 · 공유 예산 · HTTP 401/200/400), `AppleLineageMappingTest`(4), `IapVerifySwitchTest`(1).

## 4. 막기 전에 먼저 본다

`auth.presentation.guard`

전수 조사에서 요청의 `userId`만 바꾸면 남의 데이터에 닿는 구조(IDOR)를 찾았습니다. 한 번에 막으면 클라이언트가 깨질 수 있어 순서를 나눴습니다.

1. **선언 강제.** 모든 핸들러가 `@AuthOwner` · `@AuthRequired` · `@PublicApi` · `@InternalApi` 중 하나를 답니다. `ApiGradeRegistry`가 기동 시 전체를 읽고, 선언이 없으면 미분류로 남깁니다.
2. **관찰.** `AuthGuardInterceptor`는 위반을 항상 기록하되 OBSERVE 모드에서는 막지 않습니다.
3. **차단.** 그룹별 설정 한 줄(`auth.enforcement.mode.PAYMENT=ENFORCE`)로 옮깁니다. 설정이 없거나 읽을 수 없으면 OBSERVE입니다.

`EndpointClassificationTest`는 런타임 핸들러 목록으로 분류표를 생성해 [골든 파일](src/test/resources/golden/endpoint-classification.md)과 비교합니다. 새 엔드포인트가 선언 없이 들어오면 여기서 테스트가 깨집니다.

각 도메인의 `controller` 패키지에 있는 컨트롤러와 `auth.infrastructure`의 토큰 해석기는 가드를 돌려 보기 위한 예시입니다.

테스트: `EndpointClassificationTest`(3), `ApiGradeRegistryAuditTest`(5), `AuthGuardObserveModeTest`(4), `AuthGuardEnforceModeTest`(8).
