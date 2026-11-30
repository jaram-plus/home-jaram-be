# 프로젝트 게시판 (MVP) 설계

작성일 2026-11-30.

공모전·대회에 같이 나갈 사람을 구하는 게시판. 글 목록·상세·작성·수정·삭제와
참여 신청·취소만 한다.

> **계약 상태.** `docs/api/openapi.yaml` 은 FE 저장소가 소유한다. 이 기능의 경로는
> 아직 계약에 없으므로 BE 가 아래 모양을 **제안**으로 먼저 구현했다. FE 가 계약에
> 옮길 때 모양이 달라지면 BE 가 계약에 맞춘다. 계약에 들어오기 전까지 계약
> 테스트(`*ContractTest`)는 없다.

## 1. 도메인

```
project_post                          project_application
  id PK (uuid)                          id PK (uuid)
  title  varchar                        post_id      varchar ─┐ (FK 없음 — 프로젝트 관례)
  content varchar(5000)                 applicant_id varchar  │
  contest_url varchar(500) NULL         created_at            │
  capacity int                          UNIQUE(post_id, applicant_id)
  deadline date                       ◀─────────────────────────┘
  author_id varchar
  created_at / updated_at
```

- **모집 상태는 저장하지 않는다.** `신청 수 >= capacity` 이거나 `오늘(KST) > deadline`
  이면 `CLOSED`, 아니면 `RECRUITING`. 마감일 당일까지는 모집 중이다.
  저장하면 "마감일이 지났다"를 바꿔 줄 스케줄러가 필요하고, 신청 취소로 자리가 나면
  다시 열어 줄 코드가 또 필요하다.
- **신청 행이 있으면 곧 참여 확정이다.** 작성자 승인 단계가 없다.

## 2. 바뀔 수 있는 규칙 — `ProjectRecruitPolicy` 한 곳

아래는 MVP 에서 임시로 정한 규칙이다. 전부 `ProjectRecruitPolicy` 에 있고, 바꿀 때
그 파일만 고친다.

| 규칙 | 지금 | 바꾸려면 |
|---|---|---|
| 신청 = 확정 | 승인 없음 | `ProjectApplication` 에 status 를 더하고, 인원을 세는 쿼리(`ProjectApplicationRepository.count*`)를 확정 상태로 좁힌다 |
| 마감 조건 | 인원 참 or 마감일 지남 | `statusOf` |
| 마감된 글 신청 | 불가 (409 `RECRUIT_CLOSED`) | `requireCanApply` |
| 본인 글 신청 | 불가 (409 `AUTHOR_SELF`) | `requireCanApply` |
| 신청자 목록 | 작성자만 | `canViewApplicants` (`@projectAccess.canViewApplicants` 가 이것을 부른다) |

## 3. 권한

- 새 Permission `PROJECT_POST_DELETE` — 남의 게시물을 지운다. **모든 임기 직책**
  (`OFFICER_BASE`)이 갖는다. 회장·부회장은 매트릭스 구조상 자동으로 포함된다.
- 운영자도 남의 글을 **수정**하지는 못한다. 수정은 작성자만.
- 작성·신청·취소는 권한이 아니라 인증 + 1층 자격(`Eligibility.requireActive`, 작성·신청만)으로
  통과한다. 취소는 자격을 보지 않는다 — 재등록 대상이 자기 신청을 거두는 것을 막을 이유가 없다.
- 소유자 조건은 `@Component("projectAccess")` 가 `@PreAuthorize` 에서 판정한다
  (`StudyAccess`·`SeminarAccessPolicy` 와 같은 모양).

## 4. API (제안)

| 메서드 | 경로 | 게이트 | 응답 |
|---|---|---|---|
| GET | `/api/projects?page=1&size=10` | 공개 | 200 `ProjectPostPage` |
| GET | `/api/projects/{id}` | 공개 | 200 `ProjectPostDetail` |
| POST | `/api/projects` | 로그인 | 201 `ProjectPostDetail` |
| PUT | `/api/projects/{id}` | 작성자 | 200 `ProjectPostDetail` |
| DELETE | `/api/projects/{id}` | 작성자 or `PROJECT_POST_DELETE` | 204 |
| POST | `/api/projects/{id}/applications` | 로그인 | 201 |
| DELETE | `/api/projects/{id}/applications/me` | 로그인 | 204 |
| GET | `/api/projects/{id}/applications` | 작성자 | 200 `ProjectApplicant[]` |

### 스키마

```yaml
ProjectPostRequest:          # 작성·수정 공용
  title:      string, 필수, ≤100
  content:    string, 필수, ≤5000
  contestUrl: string | null, http(s):// 로 시작, ≤500
  capacity:   integer, 필수, 1..100   # 작성자를 뺀 모집 인원
  deadline:   string(date) "YYYY-MM-DD", 필수

ProjectPostSummary:          # 목록 행
  id, title, author, authorGen, contestUrl,
  cur (신청 인원), cap (모집 인원), deadline, status (RECRUITING|CLOSED), createdAt

ProjectPostDetail:           # Summary + 본문과 보는 사람 기준 값
  ...Summary, content, updatedAt,
  mine:    boolean | null    # 비로그인 null
  applied: boolean | null    # 비로그인 null

ProjectPostPage: { items: ProjectPostSummary[], page, size, total }

ProjectApplicant: { name, gen, email, appliedAt }
```

- 목록은 최신 글 먼저. `page` 는 1부터, `size` 는 1..50 (기본 10). 범위 밖은 422.
- 날짜·시각은 문자열이다 (`deadline` = ISO date, `createdAt` 등 = ISO instant) —
  다른 응답(`SeminarResponse.startsAt` 등)과 같다.

### 에러

| 상황 | HTTP | code |
|---|---|---|
| 글 없음 | 404 | `NOT_FOUND` |
| 취소할 신청이 없음 | 404 | `NOT_APPLIED` |
| 중복 신청 | 409 | `ALREADY_APPLIED` |
| 마감된 글 신청 | 409 | `RECRUIT_CLOSED` |
| 본인 글 신청 | 409 | `AUTHOR_SELF` |
| 남의 글 수정·삭제, 남의 글 신청자 조회 | 403 | `FORBIDDEN` |
| 마감일이 오늘 이전 (작성, 또는 수정에서 바꿀 때) | 422 | `VALIDATION` (`deadline`) |
| 모집 인원을 현재 신청 인원보다 작게 수정 | 422 | `VALIDATION` (`capacity`) |
| 재등록 대상·탈퇴 회원의 작성·신청 | 403 | `REREGISTRATION_REQUIRED` / `WITHDRAWN` |

## 5. 그 밖의 결정

- 신청은 게시물 행을 `PESSIMISTIC_WRITE` 로 잠그고 센다. 마지막 한 자리에 두 명이
  동시에 신청해도 정원을 넘지 않는다.
- 취소는 마감 뒤에도 된다. 정원이 차서 마감된 글은 취소로 자리가 나면 다시 모집 중이 된다.
- 글을 지우면 그 글의 신청도 함께 지운다.
- 수정에서 마감일을 바꾸지 않으면 이미 지난 마감일이라도 그대로 둘 수 있다 (본문만 고치는
  경우). 바꾼다면 오늘 이후여야 한다.
- 회원 행을 지울 때(`MemberPurger` 의 DELETED) 그 회원의 신청과 게시물(과 게시물의 신청)을
  함께 지운다. FK 가 없어 DB 가 막아 주지 않기 때문이다.
- 목록에 상태 필터·검색, 작성자 수동 마감은 MVP 밖이다.
