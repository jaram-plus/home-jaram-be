# 자람 알림 도메인 API 명세

HTTP 요청·응답의 기계 판독용 명세는 [OpenAPI](openapi.yaml)의 `notification` 태그에 있다. 이 문서는 이벤트별 수신 정책과 API 사용 예시를 함께 설명한다.

## 이벤트와 수신자

| `type` | 발생 기준 | 수신자 | 이동 경로 |
|---|---|---|---|
| `member.signup.requested` | 가입 신청 접수 성공 | 가입이 승인된 현직 회장·부회장 중 탈퇴하지 않은 회원 | `/admin/applications` |
| `seminar.created` | 세미나 개설 성공 | 발송 시점에 `ACTIVE`인 부원 | `/seminar` |
| `seminar.reminder` | 세미나 시작 24시간 전 | 발송 시점에 `ACTIVE`인 부원 | `/seminar` |
| `seminar.started` | 세미나 시작 시각 | 발송 시점에 `ACTIVE`인 부원 | `/seminar` |
| `study.creation.requested` | 스터디 개설 신청 접수 성공 | `STUDY_APPROVE` 권한이 있는 승인 회원 중 탈퇴하지 않은 회원 | `/admin/studies` |
| `study.opened` | 비공개 상태의 스터디가 공개 상태로 전환 | `ACTIVE` 상태의 모든 회원 | `/study` |
| `study.application.requested` | 스터디 지원 접수 성공 | 해당 스터디장 | `/study?manage=<studyId>` |
| `study.application.approved` | 지원 상태가 승인으로 변경 | 해당 신청자 | `/study` |
| `study.application.rejected` | 지원 상태가 반려로 변경 | 해당 신청자 | `/study` |

세미나·스터디 링크는 현재 라우터에 등록된 페이지를 사용한다. 상세 이동을 추가할 때는 `resourceId`로 항목을 선택하고 기존 접근 권한을 적용한다.

이벤트는 JSON으로 발행하며, RabbitMQ 라우팅 키는 `type`과 동일하다.

```json
{
  "eventId": "eccc65a1-5f21-443d-a3e4-2fde4d8c6a9a",
  "type": "study.application.approved",
  "version": 1,
  "occurredAt": "2026-11-26T06:00:00Z",
  "subjectId": "application-id",
  "resourceId": "study-id",
  "recipientIds": ["member-id"]
}
```

- 스터디 개설 신청·공개·지원 접수 이벤트는 선택 필드 `studyTitle`에 이벤트 발생 시점의 제목을 담는다.
- `eventId`는 UUID이며 발행 재시도와 재처리에서 유지한다. 소비자는 `eventId + recipientId`로 중복을 방지한다.
- `subjectId`는 가입 신청을 한 회원, 세미나 또는 스터디 지원 건의 식별자다. `resourceId`는 이동할 화면의 대상 식별자다. `recipientIds`는 대상 회원 ID 배열이다. 역할 기반 수신자는 발행용 이벤트를 기록할 때 조회한다.
- 날짜·시각은 UTC ISO 8601로 주고받는다. 가입 신청과 스터디 결과 등 즉시 이벤트는 업무 변경과 같은 DB 트랜잭션에서 Outbox에 기록한다.
- 개설 시 시작까지 24시간 미만이면 사전 알림을 생략한다. 일정 변경 시 미발송 예약을 재계산하고, 취소 시 제거한다. 예약 작업이 이벤트를 기록하기 직전에 현재 상태와 시각을 확인한다.
- 직접 개설은 즉시 확정되며, 슬롯을 통한 제출은 관리자 승인 시 확정된다. 반려·삭제 시 예약을 제거하고, 일정 수정 후 다시 승인하면 남은 예약을 다시 계산한다. 이미 Outbox에 기록한 알림 유형은 재승인 후에도 다시 기록하지 않는다.
- 예약 처리가 늦어 세미나가 이미 시작했다면 사전 알림은 건너뛰고 시작 알림만 처리한다. 마이그레이션 이전에 공개된 세미나에는 자동으로 예약을 추가하지 않는다.

## 알림함 HTTP API

알림함과 웹 푸시의 모든 요청에는 `Authorization: Bearer <accessToken>`을 보낸다. 로그인 정보가 없거나 유효하지 않으면 `401`을 반환한다. JSON 오류는 `code`, `message`와 선택적인 `fieldErrors`로 구성된다. 알림함의 소유자는 토큰에서 결정된다.

| 메서드 및 경로 | 요청과 응답 |
|---|---|
| `GET /api/notifications?page=0&size=20` | 최신순 목록. `200` 응답은 `{ items, page, size, totalElements }`다. 동일 생성 시각에서는 ID 내림차순으로 정렬한다. `page`는 0부터 시작하며 기본값은 `0`이다. `size`는 1~100이고 기본값은 `20`이다. 잘못된 값은 `422`를 반환한다. |
| `GET /api/notifications/unread-count` | `200` 응답은 `{ "count": 3 }`. |
| `PATCH /api/notifications/{id}/read` | 요청 본문 없이 읽음 처리하고 `204`를 반환한다. 반복 호출에도 처음 읽은 시각을 유지한다. 없는 알림이나 타인 알림은 `404`, 잘못된 UUID는 `422`를 반환한다. |
| `GET /api/notifications/stream` | `200`과 `text/event-stream`으로 본인 알림의 변경을 전달한다. 변경 이벤트 이름은 `notifications.changed`이며 `data.id`에는 알림 UUID가 들어간다. |

목록 응답 예시다. `id`는 읽음 처리에 사용하는 알림 UUID, `resourceId`는 업무 대상의 ID다. `targetPath`는 서버가 정한 사이트 내부 경로이고, `readAt`이 `null`이면 미읽음이다. 알림이 없는 페이지의 `items`는 빈 배열이다. 알림 본문과 웹 푸시에는 반려 사유 같은 민감한 세부 정보를 담지 않는다.

가입 승인 시 해당 신청을 가리키는 기존 알림의 `signupApproved`가 `true`로 표시된다. 승인한 관리자의 해당 알림은 읽음으로 바뀌며, 다른 수신자의 알림은 각자의 읽음 상태를 유지한다. 승인 완료 알림은 알림함에서 읽을 수 있다. 각 수신자에게 알림 갱신 SSE를 보낸다.

```json
{
  "items": [{
    "id": "8208d726-9f2d-41f2-9036-12d65cd9cab0",
    "type": "study.application.approved",
    "title": "스터디 지원 승인",
    "message": "스터디 지원이 승인되었습니다.",
    "targetPath": "/study",
    "resourceId": "study-id",
    "createdAt": "2026-11-26T06:00:00Z",
    "readAt": null,
    "signupApproved": false
  }],
  "page": 0,
  "size": 20,
  "totalElements": 1
}
```

### SSE 연결과 재연결

Bearer 헤더를 붙인 스트리밍 요청으로 연결한다. 서버는 `Cache-Control: no-store`, `X-Accel-Buffering: no`를 설정한다. 최초 연결 시 `:connected` 주석을 보내고, 서버의 연결 제한 시간은 60초다. 알림 저장이 커밋되면 다음 프레임을 보낸다. 각 프레임은 빈 줄로 끝난다.

```text
:connected

event:notifications.changed
data:{"id":"8208d726-9f2d-41f2-9036-12d65cd9cab0"}

```

화면은 최초 연결, 재연결, 이벤트 수신 시 목록과 미읽음 개수를 다시 조회한다. 연결이 끊긴 동안의 이벤트는 스트림에서 재전송하지 않으며, 그동안 생성된 알림은 목록 조회로 가져온다. 개별 읽음 처리는 SSE 이벤트를 발행하지 않는다.

## 웹 푸시 구독 API

| 메서드 및 경로 | 요청과 응답 |
|---|---|
| `GET /api/notifications/push/public-key` | `200` 응답은 `{ "publicKey": "…" }`다. 브라우저 구독에 사용하는 VAPID 공개 키다. 웹 푸시 서버 설정을 사용할 수 없으면 `503`을 반환한다. |
| `POST /api/notifications/push/subscriptions` | 브라우저의 `PushSubscription.toJSON()` 결과를 보낸다. `200` 응답은 `{ "id": "구독 UUID" }`다. 동일 계정의 동일 endpoint는 기존 ID를 유지하며 갱신한다. 다른 계정에 등록된 endpoint는 `409`, 잘못된 요청은 `422`를 반환한다. |
| `DELETE /api/notifications/push/subscriptions/{id}` | 본인 구독을 제거한다. 이미 해제됐거나 타인 소유인 구독에도 `204`를 반환한다. 잘못된 UUID는 `422`를 반환한다. 화면에서 해제할 때는 브라우저 구독도 해제한다. |

등록 요청에서 `endpoint`는 지원하는 푸시 서비스가 발급한 HTTPS 주소로 최대 2048자다. `keys.p256dh`는 비압축 P-256 공개 키(패딩 없는 Base64URL 87자), `keys.auth`는 패딩 없는 Base64URL 인증 시크릿(22자)이다. `expirationTime`은 Unix epoch 기준 밀리초이며, 생략하거나 `null`로 보낼 수 있다. 발송 시에도 대상을 검증하고 리디렉션을 따르지 않는다. 구독 인증 시크릿과 endpoint는 응답이나 운영 로그에 노출하지 않는다.

웹 푸시는 알림 저장이 완료된 뒤 유효한 구독으로 전달한다. 서비스 워커가 받는 페이로드는 `title`, `body`, `targetPath`로 구성된다. 푸시 발송에 실패해도 저장된 알림은 알림함에서 조회할 수 있다.
