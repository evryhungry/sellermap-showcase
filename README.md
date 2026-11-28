# sellermap-showcase

셀러맵(프로필 링크 하나로 스토어를 열고 인스타그램 DM 자동화로 판매하는 E-Commerce SaaS) 백엔드에서 결제·구독과 API 인가를 맡으며 내린 판단 세 가지를, 혼자서 빌드되고 테스트되는 작은 프로젝트로 다시 구성한 저장소입니다.

운영 저장소의 사본이 아닙니다. 판단이 담긴 부분만 남기고 주변은 최소한의 대역으로 바꿨습니다.

```bash
./gradlew test
```

JDK 17이 필요합니다. 외부 서비스 없이 H2 메모리 DB로 148개 테스트가 돕니다.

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

## 2. 어느 쪽이 먼저 와도 지급은 한 번

`sellermap.showcase.iap`

인앱 결제는 앱이 보낸 구매 응답과 스토어가 보낸 서버 알림이 같은 거래를 서로 다른 시점에 들고 옵니다. 순서는 보장되지 않고 둘 다 재전송됩니다.

`IapLedger.apply`는 두 경로가 함께 쓰는 유일한 입구입니다. 사용자 행을 잠그고, 거래 행을 유니크 키로 찾거나 만들고, 그 행의 상태로 판정합니다. 먼저 온 쪽이 `PENDING → GRANTED`로 지급하고, 나중 온 쪽은 `ALREADY_GRANTED`를 받습니다. 다시 온 거래는 구독을 스토어의 현재 만료일로 맞출 뿐 기간을 더하지 않습니다.

테스트: `IapLedgerIntegrationTest`(8, 동시 도착 6건 중 지급 1건 포함).

## 3. 막기 전에 먼저 본다

`sellermap.showcase.guard`

전수 조사에서 요청의 `userId`만 바꾸면 남의 데이터에 닿는 구조(IDOR)를 찾았습니다. 한 번에 막으면 클라이언트가 깨질 수 있어 순서를 나눴습니다.

1. **선언 강제.** 모든 핸들러가 `@AuthOwner` · `@AuthRequired` · `@PublicApi` · `@InternalApi` 중 하나를 답니다. `ApiGradeRegistry`가 기동 시 전체를 읽고, 선언이 없으면 미분류로 남깁니다.
2. **관찰.** `AuthGuardInterceptor`는 위반을 항상 기록하되 OBSERVE 모드에서는 막지 않습니다.
3. **차단.** 그룹별 설정 한 줄(`auth.enforcement.mode.PAYMENT=ENFORCE`)로 옮깁니다. 설정이 없거나 읽을 수 없으면 OBSERVE입니다.

`EndpointClassificationTest`는 런타임 핸들러 목록으로 분류표를 생성해 [골든 파일](src/test/resources/golden/endpoint-classification.md)과 비교합니다. 새 엔드포인트가 선언 없이 들어오면 여기서 테스트가 깨집니다.

`sellermap.showcase.sample`의 컨트롤러와 토큰 해석기는 가드를 돌려 보기 위한 예시입니다.

테스트: `EndpointClassificationTest`(3), `ApiGradeRegistryAuditTest`(5), `AuthGuardObserveModeTest`(4), `AuthGuardEnforceModeTest`(8).
