# sellermap-showcase

셀러맵(프로필 링크 하나로 스토어를 열고 인스타그램 DM 자동화로 판매하는 E-Commerce SaaS) 백엔드에서 정기결제, DM 통계, 인앱결제, API 인가를 맡으며 내린 판단 네 가지를, 혼자서 빌드되고 테스트되는 작은 프로젝트로 다시 구성한 저장소입니다.

운영 저장소의 사본이 아닙니다. 판단이 담긴 부분만 남기고 주변은 최소한의 대역으로 바꿨습니다.

```bash
./gradlew test
```

JDK 17이 필요합니다. 외부 서비스 없이 H2 메모리 DB로 171개 테스트가 돕니다.

## 읽는 순서

코드를 처음 보신다면 **5분** 표시 세 줄부터 보시면 됩니다. 각 판단의 배경은 아래 절에 있습니다.

| 판단 | 볼 곳 | 여기서 볼 점 | 증명하는 테스트 |
|---|---|---|---|
| **5분** 카드 사유가 확정될 때만 강등 | [RenewalDeclineClassifier L95–118](src/main/java/sellermap/showcase/renewal/RenewalDeclineClassifier.java#L95-L118) | 모르는 문구와 빈 값은 false, 곧 격리. 가맹점 사유를 카드 문구보다 먼저 거른다(L107) | [RenewalIdempotencyIntegrationTest L114](src/test/java/sellermap/showcase/renewal/RenewalIdempotencyIntegrationTest.java#L114-L115) |
| **5분** 강등은 두 길뿐, 나머지는 격리 | [SubscriptionRenewalService L32–50](src/main/java/sellermap/showcase/renewal/SubscriptionRenewalService.java#L32-L50) | 성공과 카드 사유 강등 외 실패는 모두 예외로 던진다(L48). 응답을 잃은 결제는 조회부터 | [RenewalIdempotencyIntegrationTest L96](src/test/java/sellermap/showcase/renewal/RenewalIdempotencyIntegrationTest.java#L96-L97) |
| 같은 만료일은 한 번만 청구 | [SubscriptionOrders L50–76](src/main/java/sellermap/showcase/renewal/SubscriptionOrders.java#L50-L76) | 독립 트랜잭션과 사용자 행 잠금 안에서 renewal_{사용자}_{만료일}이 PAID인지 확인(L62–66) | [RenewalIdempotencyIntegrationTest L70](src/test/java/sellermap/showcase/renewal/RenewalIdempotencyIntegrationTest.java#L70-L71) |
| 연속 격리 5건이면 멈춘다 | [SubscriptionRenewalBatch L83–123](src/main/java/sellermap/showcase/renewal/SubscriptionRenewalBatch.java#L83-L123) | 한 사용자의 예외는 격리. 빌링키 없음과 반복 격리는 서킷에 세지 않는다(L100–107) | [SubscriptionRenewalBatchTest L115](src/test/java/sellermap/showcase/renewal/SubscriptionRenewalBatchTest.java#L115-L116) |
| 통계는 조회가 아니라 저장값을 고친다 | [MongoDateWriter L24–26](src/main/java/sellermap/showcase/dmstats/MongoDateWriter.java#L24-L26)<br>[DmEventTimeBackfill L20–22](src/main/java/sellermap/showcase/dmstats/DmEventTimeBackfill.java#L20-L22) | 시간대 없는 KST 값의 저장 시점은 JVM 기본 시간대가 정한다. 9시간 보정값이 KST JVM 저장값과 같다 | [DmDailyStatsTimeZoneTest L66](src/test/java/sellermap/showcase/dmstats/DmDailyStatsTimeZoneTest.java#L66-L69) |
| **5분** 지급은 한 번만 | [IapLedger L43–79](src/main/java/sellermap/showcase/iap/IapLedger.java#L43-L79) | 사용자 행 잠금 뒤 거래 행 상태로 판정. 먼저 온 쪽만 GRANTED, 나중 쪽은 ALREADY_GRANTED | [IapLedgerIntegrationTest L64](src/test/java/sellermap/showcase/iap/IapLedgerIntegrationTest.java#L64-L65) |
| 스토어 구독 중 웹 구독 차단 | [StoreSubscriptionGuard L24–39](src/main/java/sellermap/showcase/iap/StoreSubscriptionGuard.java#L24-L39) | 권한 있음은 활성, 권한이 끝나도 스토어 재시도 중이면 막는다. 종료 시각이 지나면 알림이 없어도 풀린다 | [StoreSubscriptionGuardTest L65](src/test/java/sellermap/showcase/iap/StoreSubscriptionGuardTest.java#L65-L68) |
| 막기 전에 먼저 본다 | [ApiGradeRegistry L139–172](src/main/java/sellermap/showcase/guard/ApiGradeRegistry.java#L139-L172)<br>[AuthGuardInterceptor L114–130](src/main/java/sellermap/showcase/guard/AuthGuardInterceptor.java#L114-L130) | 위반은 항상 기록하고 막을지는 그룹별 모드가 정한다. 선언이 없으면 골든 테스트가 깬다 | [EndpointClassificationTest L41](src/test/java/sellermap/showcase/guard/EndpointClassificationTest.java#L41-L42) |

## 1. 모르는 실패는 강등하지 않고 격리한다

`sellermap.showcase.renewal`

정기결제 갱신의 처음 정책은 "1회 실패 즉시 강등"이었습니다. 그런데 운영 채널에서 가맹점 설정 오류(`[1208][실시간빌링실패|미등록 가맹점]`)가 카드사 거절과 같은 오류 유형으로 내려오는 것을 확인했습니다. 그대로였다면 설정 하나가 틀린 날 자동갱신 사용자 전원이 강등됩니다.

그래서 강등하는 길을 둘로 줄였습니다.

- 자동갱신이 꺼져 있다
- 거절 사유가 카드 측으로 **확정**됐다 (허용 목록에 있는 코드·문구)

나머지 실패는 전부 격리합니다. 구독은 그대로 두고 다음 실행에서 같은 결제 ID로 다시 시도합니다.

| 파일 | 역할 |
|---|---|
| `RenewalDeclineClassifier` | 거절 문구가 카드 사유인지 판정. 모르는 문구와 빈 값은 false(격리) |
| `SubscriptionRenewalService` | 사용자 한 명의 갱신. 강등은 정상 반환, 격리는 예외 |
| `SubscriptionOrders` | 사용자 행을 잠근 독립 트랜잭션. 결제 ID(`renewal_{사용자}_{만료일}`)가 멱등 키 |
| `SubscriptionRenewalBatch` | 한 사용자의 예외가 나머지를 막지 않게 하고, 연속 격리 5건이면 멈춤 |

서킷브레이커는 두 가지 격리를 세지 않습니다. 빌링키 없음은 결제 대행사를 부르기 전에 걸러지므로 장애 신호가 아닙니다. 만료 후 여러 날 지난 반복 격리를 세면, id 앞쪽에 몰린 영구 격리 사용자 때문에 매일 같은 자리에서 멈춰 뒤 사용자가 영영 처리되지 않습니다.

테스트: `RenewalDeclineClassifierTest`(97), `SubscriptionRenewalBatchTest`(14), `RenewalIdempotencyIntegrationTest`(9, 두 실행이 겹치는 경우와 응답을 잃은 결제 포함).

## 2. 통계는 조회가 아니라 저장값을 고친다

`sellermap.showcase.dmstats`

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

`sellermap.showcase.iap`

앱 출시 전이라 실결제로는 검증하지 못했습니다. 근거는 샌드박스와 아래 통합 · 단위 테스트까지입니다.

인앱 결제는 앱이 보낸 구매 응답과 스토어가 보낸 서버 알림이 같은 거래를 서로 다른 시점에 들고 옵니다. 순서는 보장되지 않고 둘 다 재전송됩니다.

`IapLedger.apply`는 두 경로가 함께 쓰는 유일한 입구입니다. 사용자 행을 잠그고, 거래 행을 유니크 키로 찾거나 만들고, 그 행의 상태로 판정합니다. 먼저 온 쪽이 `PENDING → GRANTED`로 지급하고, 나중 온 쪽은 `ALREADY_GRANTED`를 받습니다. 다시 온 거래는 구독을 스토어의 현재 만료일로 맞출 뿐 기간을 더하지 않습니다. 환불 · 회수된 거래는 `REVOKED`로 닫습니다.

웹 결제와 같은 구독 칸을 쓰므로, 스토어 구독이 있는 동안 웹 구독이 시작되면 같은 기간을 두 곳에서 청구하게 됩니다. `StoreSubscriptionGuard.webStartBlock`이 웹 경로의 유일한 판정입니다.

- 스토어 구독이 지금 권한을 쥐고 있다(자동갱신을 끈 구독도 만료 전까지 포함) → 막음
- 권한은 끝났지만 스토어가 결제를 재시도하는 중이다 → 막음. 재시도가 성공하는 순간 이중 청구가 되기 때문
- 스토어 구독 행이 없어도 앱 구매가 끝나지 않았다(결제 시트 · 서버 검증 전 창) → 막음
- 만료 · 회수 · 재시도 기한이 지났다 → 허용. 만료 알림이 누락돼도 기록된 종료 시각이 지나면 풀린다

| 파일 | 역할 |
|---|---|
| `IapLedger` | 두 경로의 유일한 입구. 먼저 온 쪽만 지급, 회수는 REVOKED |
| `IapPurchaseFact` | 스토어 API로 다시 확인한 거래 사실. 결제 보류 · 샌드박스 · 모르는 상품을 판정 |
| `StoreLineage` | 스토어 구독 하나의 요약. 권한 있음과 재시도 중을 시각으로 판정 |
| `StoreSubscriptionGuard` | 웹 구독 시작을 막는 사유. 웹 코드는 이 판정만 부른다 |

여기 옮기지 않은 것: App Store Server API · Google Play API 호출, 스토어 알림 수신(Outbox에 먼저 쓰고 처리 뒤 ack, Google 알림의 Pub/Sub OIDC 토큰 검증), Google 정기 대조. 운영 저장소에 있고, 이 저장소는 그 결과로 만들어진 사실을 판정하는 부분만 담았습니다.

테스트: `IapLedgerIntegrationTest`(8, 동시 도착 6건 중 지급 1건 포함), `StoreSubscriptionGuardTest`(12, 만료 알림 누락 · 재시도 기한 경계 포함).

## 4. 막기 전에 먼저 본다

`sellermap.showcase.guard`

전수 조사에서 요청의 `userId`만 바꾸면 남의 데이터에 닿는 구조(IDOR)를 찾았습니다. 한 번에 막으면 클라이언트가 깨질 수 있어 순서를 나눴습니다.

1. **선언 강제.** 모든 핸들러가 `@AuthOwner` · `@AuthRequired` · `@PublicApi` · `@InternalApi` 중 하나를 답니다. `ApiGradeRegistry`가 기동 시 전체를 읽고, 선언이 없으면 미분류로 남깁니다.
2. **관찰.** `AuthGuardInterceptor`는 위반을 항상 기록하되 OBSERVE 모드에서는 막지 않습니다.
3. **차단.** 그룹별 설정 한 줄(`auth.enforcement.mode.PAYMENT=ENFORCE`)로 옮깁니다. 설정이 없거나 읽을 수 없으면 OBSERVE입니다.

`EndpointClassificationTest`는 런타임 핸들러 목록으로 분류표를 생성해 [골든 파일](src/test/resources/golden/endpoint-classification.md)과 비교합니다. 새 엔드포인트가 선언 없이 들어오면 여기서 테스트가 깨집니다.

`sellermap.showcase.sample`의 컨트롤러와 토큰 해석기는 가드를 돌려 보기 위한 예시입니다.

테스트: `EndpointClassificationTest`(3), `ApiGradeRegistryAuditTest`(5), `AuthGuardObserveModeTest`(4), `AuthGuardEnforceModeTest`(8).
