# 엔드포인트 등급 분류표 (골든 파일)

> 이 파일은 손으로 고치지 않는다. `EndpointClassificationTest`가 런타임 핸들러 목록과 등급 선언에서
> 생성하고, 생성 결과와 다르면 테스트가 실패한다. 분류를 바꾸려면 컨트롤러의 어노테이션을 고친 뒤
> 테스트가 출력한 `build/endpoint-classification.actual.md`로 이 파일을 교체한다.

- 핸들러 9건
- 등급: {AUTH_OWNER=4, AUTH_REQUIRED=2, INTERNAL=1, PUBLIC=2}

| # | HTTP 메서드 | 경로 | 컨트롤러#메서드 | 등급 | 그룹 | 대상 사용자 식별 | 근거 |
|---:|---|---|---|---|---|---|---|
| 1 | `DELETE` | `/images/{imageId}` | `MediaController#deleteImage` | `AUTH_OWNER` | `MEDIA` | `{imageId}` → ImageOwnerResolver | - |
| 2 | `GET` | `/me` | `AccountController#me` | `AUTH_REQUIRED` | `USER` | - | - |
| 3 | `POST` | `/payment/iap/transactions/verify` | `IapController#verify` | `AUTH_REQUIRED` | `PAYMENT` | - | - |
| 4 | `GET` | `/payment/plans` | `PaymentController#plans` | `PUBLIC` | `PAYMENT` | - | 가격표는 로그인 전 화면에 노출된다 |
| 5 | `POST` | `/payment/refund/{userId}` | `PaymentController#refund` | `AUTH_OWNER` | `PAYMENT` | 경로 `{userId}` | - |
| 6 | `GET` | `/stores/{handle}` | `AccountController#store` | `PUBLIC` | `USER` | - | 프로필 링크로 누구나 여는 스토어 화면 |
| 7 | `POST` | `/subscription/payment-info/{userId}` | `PaymentController#registerSubscription` | `AUTH_OWNER` | `PAYMENT` | 경로 `{userId}` | - |
| 8 | `GET` | `/users/{userId}/design` | `DesignController#getUserDesign` | `AUTH_OWNER` | `USER_DESIGN` | 경로 `{userId}` | - |
| 9 | `POST` | `/webhooks/store-notifications` | `AccountController#storeNotification` | `INTERNAL` | `USER` | - | 스토어 알림 서명 검증 |
