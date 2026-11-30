# 알림 개발 환경

백엔드 레포 루트에서 Docker Compose로 PostgreSQL과 RabbitMQ를 실행한다. 이 스택은 로컬 개발용 계정과 로컬호스트 포트를 사용한다. RabbitMQ는 [공식 관리 UI 포함 이미지](https://www.rabbitmq.com/docs/download)를 사용한다.

```sh
docker compose -f docker-compose.dev.yml up -d --wait
```

별도 터미널에서 기존 로컬 JWT 설정을 환경변수로 준비한 뒤 백엔드를 실행한다.

```sh
DB_URL="jdbc:postgresql://127.0.0.1:${JARAM_DEV_POSTGRES_PORT:-5434}/jaram" \
DB_USER=jaram DB_PASSWORD=jaram \
JARAM_NOTIFICATIONS_ENABLED=true \
SPRING_RABBITMQ_HOST=127.0.0.1 SPRING_RABBITMQ_PORT="${JARAM_DEV_AMQP_PORT:-5672}" \
SPRING_RABBITMQ_USERNAME=jaram SPRING_RABBITMQ_PASSWORD=jaram-dev \
./gradlew bootRun
```

RabbitMQ 관리 UI는 기본 포트 15672에서 계정 `jaram`, 비밀번호 `jaram-dev`로 접속한다. `JARAM_NOTIFICATIONS_ENABLED=true`로 Outbox 발행 작업과 알림 소비자를 활성화한다.

```sh
docker compose -f docker-compose.dev.yml ps
docker compose -f docker-compose.dev.yml exec -u rabbitmq rabbitmq rabbitmq-diagnostics -q check_port_connectivity
docker compose -f docker-compose.dev.yml down
```

PostgreSQL과 RabbitMQ 데이터는 Compose 프로젝트의 볼륨에 유지된다.

업무 서비스는 자신의 트랜잭션 안에서 `NotificationOutbox.enqueue`를 호출한다. 브로커 수락과 라우팅 성공이 확인되면 발행 완료로 표시하며, 확인에 실패하면 Outbox에서 최대 60초 간격으로 재시도한다. 소비자는 DB 커밋 뒤 메시지를 확인 처리한다. 일시적인 DB 오류는 총 3번까지 시도하며, 최종 실패나 유효하지 않은 메시지는 `jaram.notifications.dlq`로 이동한다.

## 알림 장애 확인과 DLQ 재처리

### 실패 위치 확인

1. `notification_outbox`에서 `event_id`에 해당하는 `routing_key`, `published_at`, `attempts`, `next_attempt_at`을 확인한다. `published_at`이 비어 있으면 발행 확인을 기다리는 상태다. `attempts`가 증가하면 백엔드 발행 로그와 RabbitMQ 연결·라우팅을 확인한다. 브로커를 복구하면 이 행은 자동으로 다시 발행된다.
2. `published_at`이 있으면 같은 RabbitMQ vhost의 `jaram.notifications.dlq`에서 AMQP `message_id`, 본문의 `eventId`, `type`, `resourceId`, `occurredAt`을 확인한다. `x-death` 헤더의 원본 큐, 사유, 라우팅 키를 보고 소비자 로그와 대조한다. 본문을 확인할 때는 메시지가 큐에 유지되는 방식으로 조회한다. 조사 기록에는 필요한 식별자와 오류만 남긴다.
3. 백엔드 로그에서 JSON 파싱 오류, 지원하지 않는 이벤트 버전, 라우팅 키 불일치, DB 오류 등 실제 원인을 확인한다. `notification`을 `event_id`로 조회해 이미 저장된 수신자를 확인한다. `x-death`의 `count`는 dead-letter 횟수다. 일시적인 DB 오류는 첫 시도를 포함해 최대 3번 처리한다.

### 원래 이벤트 ID로 재처리

1. 원인을 해결한 뒤 이벤트가 여전히 유효한지 판단한다. 본문을 읽을 수 없다면 AMQP `message_id`로 Outbox 원본을 찾는다. 원래 이벤트 ID와 유효한 원본 본문을 확인할 수 없는 메시지는 조사 대상으로 보류한다.
2. 같은 vhost에서 메시지 한 건을 수동 ACK 모드로 가져온다. DLQ의 유효한 JSON 본문 또는 확인한 Outbox 원본을 `jaram.notifications.events`에 지속 메시지로 발행한다(`content_type=application/json`, `delivery_mode=2`). 라우팅 키는 본문의 `type`을 사용한다. 본문의 `eventId`와 AMQP `message_id`에 같은 원래 UUID를 사용하고, 원래 수신자 목록과 `occurredAt`을 유지한다.
3. `mandatory` 발행에서 브로커 ACK를 받고 반환 메시지가 없으면 DLQ 원본을 ACK한다. 발행 실패나 결과 불명확 시에는 원본을 큐에 다시 넣어 확인한다. `notification`에서 저장 대상 수신자마다 같은 `(event_id, recipient_id)`가 한 건인지, 같은 메시지가 DLQ에 다시 들어오지 않았는지 확인한다.

### 오래된 세미나 알림 판단

| 유형 | 재처리 전 확인 |
| --- | --- |
| `seminar.created` | 세미나가 여전히 공개 상태이고, 현재 시점에 개설 알림을 보내는 의미가 있을 때 재발행한다. |
| `seminar.reminder` | 최신 승인 상태와 시작 시각을 확인한다. 이미 시작했거나 취소·반려·삭제되었거나 이전 일정을 기준으로 생성된 메시지는 재발행 대상에서 제외한다. |
| `seminar.started` | 최신 일정 기준으로 이미 시작했고 알림이 여전히 유효할 때 재발행한다. 일정이 바뀌었거나 이미 종료된 건은 재발행 대상에서 제외한다. 종료 여부나 유효성을 확인할 수 없으면 보류한다. |

예약 스케줄러는 세미나가 시작한 뒤 처리하는 사전 알림을 건너뛴다. DLQ 재발행은 해당 스케줄러를 거치지 않으므로 담당자가 최신 일정과 상태를 직접 확인해야 한다. 시작 알림의 최대 허용 지연 시간과 DLQ 재처리 담당자는 운영 결정 사항으로 남긴다.

## 웹 푸시 설정과 프론트엔드 연동

백엔드 실행 환경에 아래 값을 주입한다. Compose를 사용하면 백엔드 서비스의
`environment`에 전달하고 컨테이너를 다시 생성한다.

| 환경 변수 | 값 |
|---|---|
| `JARAM_NOTIFICATIONS_ENABLED` | `true`. RabbitMQ 알림 발행·소비를 활성화한다. |
| `JARAM_NOTIFICATIONS_PUSH_VAPID_PUBLIC_KEY` | P-256 공개 키. 패딩 없는 Base64URL 형식의 65바이트 비압축 점. |
| `JARAM_NOTIFICATIONS_PUSH_VAPID_PRIVATE_KEY` | 같은 키 쌍의 32바이트 개인 키. 패딩 없는 Base64URL 형식으로 백엔드에만 주입한다. |
| `JARAM_NOTIFICATIONS_PUSH_VAPID_SUBJECT` | 푸시 서비스에 제공할 `mailto:` 운영 연락처 또는 HTTPS URL. |

VAPID 설정을 전부 비워 두면 푸시 발송은 비활성화되고 공개 키 API는 `503`을 반환한다.
설정 일부가 비었거나 키 쌍이 일치하지 않으면 시작 시 오류가 발생한다.
구독을 유지하려면 재시작 후에도 같은 키 쌍을 사용한다.

프론트엔드는 HTTPS 또는 localhost에서 서비스 워커를 등록한다. 로그인한 사용자의
Bearer JWT로 공개 키를 조회하고, Base64URL 디코딩 결과를 `PushManager.subscribe`의
`applicationServerKey`에 전달한다. 반환된 `PushSubscription.toJSON()`을 구독 API에
보내고, 응답의 `id`를 해제할 때 사용한다. 서비스 워커는 푸시 데이터에서
`title`, `body`, `targetPath`를 읽는다. `targetPath`는 기존 알림함과 같은 사이트 내부 경로다.

푸시 전송은 알림 커밋 후 메모리 큐에서 실행한다. 실패와 큐 포화는 운영 로그에 기록하며,
발송을 재시도하지 않는다. 알림함과 SSE는 푸시 전송 결과와 독립적으로 동작한다.
