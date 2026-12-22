---
title: RecycleMap 1~2주차 진행 정리
date: 2026-12-20
tags:
  - recyclemap
  - 진행정리
  - 아키텍처
---

# RecycleMap 1~2주차 진행 정리

기준: 2026-12-20, 백엔드 `pivot` 브랜치 커밋 `2c1549a`

> [!summary] 한눈에
> - **무엇을 하나**: 시민용 분리수거 가이드를 **B2B 폐기물 수거·처리 물류 + 정산 플랫폼**으로 바꾸는 중이다.
> - **어디까지 왔나**: 8주 계획 중 2주차까지 끝났다. 새 기능을 얹기 전의 백엔드 기초 공사다.
> - **결과**: PR 9개 머지, 테스트 5개 → **99개**, 모듈 순환 의존 3개 → **0개**.
> - **아직 아닌 것**: 전자인계서 같은 새 기능과 프론트 개발은 시작 전이다. 운영 서버에도 배포하지 않았다(`main`은 `79818b1` 그대로).

구조도를 크게 보려면 같은 폴더의 `recyclemap-structure.canvas`를 Obsidian에서 연다.

## 목차

1. [전체 일정과 현재 위치](#1.%20전체%20일정과%20현재%20위치)
2. [시스템 구성](#2.%20시스템%20구성)
3. [1주차 기반 정리](#3.%201주차%20기반%20정리)
4. [2주차 모듈러 모놀리스](#4.%202주차%20모듈러%20모놀리스)
5. [2주차 후속 수정](#5.%202주차%20후속%20수정)
6. [데이터베이스 구조](#6.%20데이터베이스%20구조)
7. [테스트 현황](#7.%20테스트%20현황)
8. [남은 문제와 할 일](#8.%20남은%20문제와%20할%20일)
9. [다음 단계 3주차](#9.%20다음%20단계%203주차)
10. [면접 포인트](#10.%20면접%20포인트)

---

## 1. 전체 일정과 현재 위치

왜 바꾸나: 분리수거 가이드는 조회 위주라 동시 수정이나 데이터 불일치 같은 문제가 생기지 않는다. 폐기물 물류는 배출자·운반자·처리자의 기록이 서로 맞아야 해서 그런 문제가 실제로 생긴다. 자세한 이유는 [pivot-logistics.md](./pivot-logistics.md)에 있다.

```mermaid
flowchart LR
  W1["W1<br/>기반 정리<br/>완료"] --> W2["W2<br/>모듈러 모놀리스<br/>완료"]
  W2 --> W3["W3<br/>전자인계서<br/>역할 권한 · MQTT 계근"]
  W3 --> W4["W4<br/>배차<br/>경로 최적화"]
  W4 --> W5["W5<br/>정산<br/>MVP"]
  W5 --> W6["W6<br/>계근 대사<br/>SPC · 클레임"]
  W6 --> W7["W7<br/>위치 추적<br/>Kafka"]
  W7 --> W8["W8<br/>선택 과제<br/>포트폴리오"]
  classDef done fill:#2e7d32,color:#ffffff,stroke:#1b5e20
  classDef next fill:#f9a825,color:#000000,stroke:#f57f17
  classDef mvp fill:#1565c0,color:#ffffff,stroke:#0d47a1
  class W1,W2 done
  class W3 next
  class W5 mvp
```

초록은 완료, 노랑은 다음 차례, 파랑은 MVP다. MVP가 끝나는 5주차에 `pivot`을 `main`에 합쳐 운영에 배포할 계획이다.

### 머지 기록

| 순서 | PR | 내용 | 주차 | 머지(한국 시간) |
|---|---|---|---|---|
| 1 | [#3](https://github.com/jaewon3640/RecycleMap_backend/pull/3) | 비밀값 환경변수화, PR에서 CI 실행, 이미지 이름 통일 | 1 | 12-18 17:47 |
| 2 | [#1](https://github.com/jaewon3640/RecycleMap_backend/pull/1) | 스모크 테스트, 토큰 갱신 락 소유자 검증 | 1 | 12-18 17:52 |
| 3 | [#4](https://github.com/jaewon3640/RecycleMap_backend/pull/4) | 예외를 알맞은 HTTP 상태로 변환 | 1 | 12-18 17:56 |
| 4 | [#2](https://github.com/jaewon3640/RecycleMap_backend/pull/2) | 안 쓰는 세션 코드와 의존성 제거 | 1 | 12-18 17:59 |
| 5 | [#5](https://github.com/jaewon3640/RecycleMap_backend/pull/5) | Flyway 도입 | 1 | 12-18 18:06 |
| 6 | [#6](https://github.com/jaewon3640/RecycleMap_backend/pull/6) | 클래스를 모듈별 패키지로 이동 | 2 | 12-19 18:55 |
| 7 | [#7](https://github.com/jaewon3640/RecycleMap_backend/pull/7) | 모듈 간 Port, 인증 분리, ArchUnit | 2 | 12-19 19:10 |
| 8 | [#8](https://github.com/jaewon3640/RecycleMap_backend/pull/8) | 로그아웃 토큰 500 → 401 | 2 | 12-19 19:11 |
| 9 | [#9](https://github.com/jaewon3640/RecycleMap_backend/pull/9) | 캐시 키에 버전 추가 | 2 | 12-19 19:11 |

---

## 2. 시스템 구성

### 운영 환경

AWS EC2 한 대(RAM 2GB)에서 컨테이너 6개가 돈다. 이번 작업으로 바뀌지 않았다.

```mermaid
flowchart LR
  U["사용자 브라우저"] --> FE["frontend<br/>Nginx + React"]
  subgraph EC2["AWS EC2 · docker compose"]
    FE -->|"/api 프록시"| APP["app<br/>Spring Boot 3.5.9"]
    APP --> DB[("db<br/>MySQL 8")]
    APP --> RD[("redis<br/>캐시 · 로그인 토큰")]
    PR["prometheus"] -->|"지표 수집"| APP
    GF["grafana"] --> PR
  end
```

### 브랜치와 배포

```mermaid
flowchart TD
  C["로컬에서 커밋"] --> T["로컬 전체 테스트"]
  T -->|"통과하면 push"| P["pivot 브랜치"]
  P -->|"5주차 MVP 때 머지"| M["main 브랜치"]
  M --> B["GitHub Actions<br/>빌드 + 테스트"]
  B --> H["Docker Hub<br/>jaewon0009/recycle-app"]
  H --> E["EC2 자동 배포"]
  classDef danger fill:#c62828,color:#ffffff,stroke:#8e0000
  class M danger
```

> [!warning] 작업 방식이 바뀌었다 (2026-12-19)
> - PR을 만들지 않고 `pivot`에 바로 커밋한다.
> - CI는 `pivot`·`main` 대상 PR과 `main` push에서만 돈다. `pivot`에 바로 push하면 **자동 테스트가 없으므로** push 전에 로컬 전체 테스트를 통과시킨다.
> - `main` push는 곧 운영 배포라 먼저 확인을 받는다.

---

## 3. 1주차 기반 정리

테이블과 기능이 크게 늘기 전에 안전장치를 만들었다. 항목별 상세는 [week1-foundation.md](./week1-foundation.md)에 있다.

### 3-1. 스모크 테스트

- **문제**: 테스트가 5개뿐이라 구조를 바꿔도 깨졌는지 알 수 없었다.
- **해결**: 지역, 배출 요령, 배출 일정, 게시판, 토큰 갱신을 검사하는 테스트 8개를 추가했다. 캐시를 쓰는 API는 두 번 호출해 캐시에서 읽는 경우까지 본다.
- **효과**: 2주차에 코드를 크게 옮길 때 "기능이 그대로인지" 확인하는 기준이 됐다.

### 3-2. 토큰 갱신 락: 남의 락을 지우는 버그

락은 같은 사용자의 토큰 갱신이 동시에 처리되지 않게 막는 장치다. 예전에는 락 값이 모두 `"1"`이고 끝나면 무조건 지웠다.

**수정 전**

```mermaid
sequenceDiagram
  participant A as 요청 A
  participant R as Redis 락
  participant B as 요청 B
  A->>R: 락 획득 (값 "1", 10초)
  Note over A: 작업이 10초를 넘김
  Note over R: A의 락 만료
  B->>R: 락 획득 (값 "1")
  A->>R: 작업 끝, 락 삭제
  Note over R,B: B의 락이 지워짐
```

**수정 후**

```mermaid
sequenceDiagram
  participant A as 요청 A
  participant R as Redis 락
  participant B as 요청 B
  A->>R: 락 획득 (값 = A의 UUID)
  Note over R: A의 락 만료
  B->>R: 락 획득 (값 = B의 UUID)
  A->>R: 내 UUID일 때만 삭제 (Lua)
  R-->>A: 값이 달라 삭제하지 않음
  Note over R,B: B의 락 유지
```

비교와 삭제를 Lua 스크립트 하나로 묶어서 그 사이에 다른 요청이 끼어들 수 없다. 락이 이미 잡혀 있으면 409를 돌려준다. `RefreshLockTest` 4개로 확인했다.

### 3-3. 에러 응답 정리

- **문제**: 데이터가 없어도 400, 클라이언트가 파라미터를 빠뜨려도 500이 나갔다. 응답 본문도 문자열과 JSON이 섞여 있었다.
- **해결**: `ErrorCode` enum이 상태 코드와 메시지를 갖고, 예외 처리기가 `{code, message}` 형식으로 응답한다.

| 상황 | 이전 | 이후 | `code` |
|---|---|---|---|
| 데이터 없음 | 400 | **404** | `*_NOT_FOUND` |
| 로그인 실패 | 400 | **401** | `INVALID_CREDENTIALS` |
| 이메일 중복 | 400 | **409** | `DUPLICATE_EMAIL` |
| 필수 파라미터 누락 | 500 | **400** | `MISSING_PARAMETER` |
| 비밀번호 확인 불일치 | 400, 문자열 | 400, JSON | `PASSWORD_MISMATCH` |
| 토큰 갱신 동시 요청 | 409, 문자열 | 409, JSON | `REFRESH_IN_PROGRESS` |

없는 이메일과 틀린 비밀번호에는 같은 메시지를 준다. 응답만 보고 가입 여부를 알아낼 수 없게 하려는 것이다.

> [!note] 예외가 하나 있다
> 로그인이 필요한 API를 인증 없이 부르면 Spring Security가 먼저 막는다. 이때 본문은 `{error, message}`라 `code`가 없다. 프론트는 상태 코드 401만 보고 판단하므로 영향이 없다.

### 3-4. Flyway 도입

Flyway는 DB 구조 변경을 번호가 붙은 SQL 파일로 관리하는 도구다.

- **문제**: 운영 DB 구조를 Hibernate가 알아서 바꿨고 이력이 없었다. 초기 데이터 파일은 테이블 8개를 비우고 다시 넣는 방식이라, 설정을 켠 채 재시작하면 운영 데이터가 사라질 수 있었다.
- **해결**: 구조는 `V1`, `V2` 파일로만 바꾸고, 앱은 시작할 때 구조가 맞는지 검사만 한다.

```mermaid
flowchart TD
  S["앱 시작"] --> Q{"Flyway 기록이 있나?"}
  Q -->|"빈 DB"| V1["V1__baseline.sql 실행<br/>테이블 생성"]
  Q -->|"기존 운영 DB, 기록 없음"| BL["버전 1로 기록만<br/>V1은 실행하지 않음"]
  Q -->|"기록 있음"| NV["새 V 파일만 실행"]
  V1 --> R["R__reference_data.sql<br/>지역 · 일정 · 배출 요령<br/>파일이 바뀌었을 때만 실행"]
  BL --> R
  NV --> R
  R --> VAL{"Hibernate validate<br/>코드와 DB 구조가 맞나?"}
  VAL -->|"맞음"| OK["정상 기동"]
  VAL -->|"다름"| NG["기동 실패<br/>DB는 바꾸지 않음"]
```

> [!warning] 운영에 처음 적용할 때
> 배출 일정과 배출 요령은 파일 값으로 **덮어써진다**. 운영에서 손으로 고친 값이 있으면 사라진다. 회원, 게시글, 피드백은 건드리지 않는다.

### 3-5. 안 쓰는 코드, 비밀값, CI

| 문제 | 해결 |
|---|---|
| JWT로 바꾼 뒤에도 세션 로그인 코드가 남아 있음 | `SessionAuthController`, `SessionConst`와 의존성 3개 제거 |
| JWT 키와 DB 비밀번호가 설정 파일에 커밋됨 | 환경변수로만 받음. 없으면 앱이 시작하지 않음 |
| CI가 `main` push 때만 돌아 머지 전에 확인 불가 | PR에서도 빌드와 테스트 실행 |
| Docker 이미지 이름이 세 곳에서 모두 다름 | `jaewon0009/recycle-app:latest`로 통일 |
| 부하 테스트 결과물이 저장소에 있음 | 추적 해제 (약 8만 4천 줄 감소) |

---

## 4. 2주차 모듈러 모놀리스

**모듈러 모놀리스**는 앱은 하나로 배포하되, 안쪽 코드를 도메인별 모듈로 나누고 경계를 지키는 구조다.

### 4-1. 왜 MSA가 아닌가

- 혼자 개발해서 서비스를 따로 배포하는 이점이 없다.
- EC2 메모리 2GB에 이미 컨테이너 6개가 돌아 서비스를 더 띄울 여유가 없다.
- 앞으로 인계서 상태 변경, 이력, 배차 확정이 한 트랜잭션이어야 한다. 서비스를 나누면 이 처리가 훨씬 복잡해진다.

### 4-2. 폴더 구조 전후

예전에는 기능 하나를 고치려면 폴더 4곳을 오가야 했다.

```mermaid
flowchart LR
  subgraph OLD["이전: 계층별"]
    direction TB
    O1["controller/<br/>모든 도메인"]
    O2["service/<br/>모든 도메인"]
    O3["Repository/<br/>모든 도메인"]
    O4["domain/<br/>모든 도메인"]
    O1 --> O2 --> O3 --> O4
  end
  subgraph NEW["이후: 도메인별"]
    direction TB
    N1["auth/"]
    N2["region/"]
    N3["catalog/"]
    N4["board/"]
    N5["feedback/"]
    N6["common/"]
  end
  OLD ==>|"클래스 77개 이동"| NEW
```

| 모듈 | 맡은 일 | 다른 모듈에 공개하는 것 |
|---|---|---|
| `auth` | 회원, 로그인, JWT, 토큰 저장 | `UserQueryPort`, `User`, `Role`, `UserNotFoundException` |
| `region` | 지역 | `RegionQueryPort`, `RegionLinkPort`, `Region`, `RegionView`, `RegionDTO`, `RegionNotFoundException` |
| `catalog` | 배출 요령, 배출 일정 | `TrashDetailQueryPort`, `TrashDetailNotFoundException` |
| `board` | 게시글, 댓글 | 없음 |
| `feedback` | 피드백, 답변 | 없음 |
| `common` | 공용 설정, 예외, 로깅 | 전체 |

공개하지 않는 코드는 모두 각 모듈의 `internal` 폴더에 있다.

```text
com/example/RecycleProject/
├── auth/
│   ├── UserQueryPort.java        ← 다른 모듈이 쓰는 창구
│   ├── User.java · Role.java · UserNotFoundException.java
│   └── internal/                 ← 다른 모듈 접근 금지
│       ├── config/       SecurityConfig, PasswordConfig
│       ├── constants/    RedisKeys
│       ├── controller/   LoginController, UserRegionController
│       ├── dto/ · exception/ · repository/
│       ├── jwt/          JwtAuthenticationFilter, JwtTokenProvider, RefreshLock
│       ├── service/      AuthService, UserService
│       └── token/        TokenStore, RedisTokenStore
├── region/
│   ├── RegionQueryPort.java · RegionLinkPort.java
│   ├── Region.java · RegionView.java · RegionDTO.java · RegionNotFoundException.java
│   └── internal/         controller, repository, service
├── catalog/
│   ├── TrashDetailQueryPort.java · TrashDetailNotFoundException.java
│   └── internal/         controller, domain, dto, exception, repository, service
├── board/internal/       controller, domain, dto, exception, repository, service
├── feedback/internal/    controller, domain, dto, exception, repository, service
└── common/               aop, config, dto, exception
```

### 4-3. 모듈 의존 관계 전후

화살표는 "왼쪽이 오른쪽을 안다"는 뜻이고, 숫자는 클래스 사이의 연결 수다. 모든 모듈이 쓰는 `common`(27개)은 그림에서 뺐다.

**이전: 37개, 순환 3개** (빨간 화살표가 순환을 만든다)

```mermaid
flowchart LR
  board -->|6| auth
  feedback -->|5| auth
  feedback -->|5| catalog
  catalog -->|13| region
  auth -->|4| region
  region -->|2| catalog
  region -->|1| auth
  auth -->|1| board
  linkStyle 5,6,7 stroke:#c62828,stroke-width:3px
```

**이후: 24개, 순환 0개** (모든 화살표가 한 방향)

```mermaid
flowchart LR
  board -->|6| auth
  feedback -->|5| auth
  feedback -->|2| catalog
  catalog -->|6| region
  auth -->|5| region
```

| | 이전 | 이후 |
|---|---|---|
| 모듈 순환 | 3 | **0** |
| 기능 모듈 간 의존 | 37 | **24** |
| 기능 모듈 → `common` | 27 | 27 |
| 전체 의존 | 64 | 51 |
| 모듈을 넘는 엔티티 연관 | 필드 9개 | 필드 3개 |

**순환을 없앤 방법**

| 순환 | 원인 | 해결 |
|---|---|---|
| `region` ↔ `catalog` | `Region`이 배출 요령·일정 목록을 들고 있음 | 쓰이지 않던 목록 필드 제거 |
| `auth` ↔ `board` | `User`가 게시글 목록을 들고 있음 | 쓰이지 않던 목록 필드 제거 |
| `auth` ↔ `region` | 지역 컨트롤러가 회원 서비스를 호출 | 해당 API를 `auth`로 이동. 주소와 응답은 동일 |

### 4-4. Port: 모듈 사이의 창구

다른 모듈의 Repository를 직접 쓰지 않고, 그 모듈이 공개한 인터페이스(Port)로만 요청한다.

```mermaid
flowchart LR
  subgraph FB["feedback"]
    FS["FeedbackService"]
  end
  subgraph BD["board"]
    BS["BoardService"]
  end
  subgraph AU["auth"]
    UQ{{"UserQueryPort"}}
    AI["internal"]
    AI -.->|"구현"| UQ
  end
  subgraph CT["catalog"]
    TQ{{"TrashDetailQueryPort"}}
    CI["internal"]
    CI -.->|"구현"| TQ
  end
  subgraph RG["region"]
    RQ{{"RegionQueryPort"}}
    RL{{"RegionLinkPort"}}
    RI["internal"]
    RI -.->|"구현"| RQ
    RI -.->|"구현"| RL
  end
  FS --> UQ
  FS --> TQ
  BS --> UQ
  CI --> RQ
  AI --> RL
```

> [!info] "전부 Port 경유"는 다 채우지 못했다
> 남은 24개 중 15개는 Port를 거치고, 9개는 `User`(7개)와 `Region`(2개) 엔티티를 직접 쓴다. 아래 연관 3개를 남겼기 때문이다.
>
> | 남긴 연관 | 이유 |
> |---|---|
> | `Board.user` | 목록을 한 번에 읽는 쿼리가 쓴다. 끊으면 N+1이 되살아나거나 SQL이 바뀐다 |
> | `Feedback.user` | 응답에 작성자 이름이 필요하다. 바꾸면 쿼리가 달라진다 |
> | `User.region` | 기존 테스트가 직접 읽는다 |
>
> 이 세 개는 테스트에 이름으로 적혀 있어서 새 연관이 늘면 테스트가 실패한다.

### 4-5. 인증 코드 분리

```mermaid
flowchart TD
  LC["LoginController<br/>HTTP 처리만"] --> AS["AuthService<br/>가입 · 로그인 · 로그아웃 · 갱신"]
  JF["JwtAuthenticationFilter<br/>요청마다 토큰 확인"] --> TS{{"TokenStore<br/>토큰 저장 창구"}}
  AS --> TS
  AS --> RL["RefreshLock<br/>동시 갱신 방지"]
  TS -.->|"구현"| RTS["RedisTokenStore"]
  RTS --> RD[("Redis<br/>refresh:* · blacklist:*")]
  RL --> RD
```

예전에는 컨트롤러가 Redis를 직접 다뤘다. 이제 `TokenStore` 뒤로 감춰서, `AuthServiceTest` 10개는 Redis나 DB 없이 돈다. Redis 키, 값, 유효 시간은 그대로다.

### 4-6. 경계를 지키는 자동 검사

문서로만 정한 규칙은 시간이 지나면 깨진다. 그래서 ArchUnit 테스트가 규칙을 검사한다. 규칙마다 일부러 어겨서 실제로 실패하는 것도 확인했다.

| 규칙 | 일부러 어긴 방법 | 결과 |
|---|---|---|
| 모듈끼리 순환 금지 | `region`이 `auth`를 참조 | 실패 확인 |
| 다른 모듈의 `internal` 접근 금지 | `board`가 `UserRepository`를 참조 | 실패 확인 |
| `common`은 기능 모듈을 모름 | `common`이 `RegionView`를 참조 | 실패 확인 |
| 모듈을 넘는 엔티티 연관은 목록에 있는 것만 | `Board`에 `Region` 연관 추가 | 실패 확인 |
| 게시글 목록 쿼리 수 유지 (별도 테스트) | 한 번에 읽는 설정 제거 | 2개여야 할 쿼리가 31개, 실패 확인 |

### 4-7. 기능이 그대로인지 확인한 방법

작업 전후 버전에 **같은 요청 57개**를 보내 비교했다. 모든 API와 4xx 에러 상황을 포함한다.

- 상태 코드와 응답 본문이 모두 같다.
- 조회 쿼리 수가 같다. 게시글 30개 목록은 전후 모두 2개다.
- 저장 요청 2개는 쓰이지 않던 조회가 빠져 쿼리가 하나씩 줄었다(게시글 작성 3 → 2, 일정 저장 4 → 3).
- DB 구조는 바뀌지 않았다.

> [!bug] 옮기다가 발견한 조용한 고장
> 패키지를 옮기자 요청 로그가 **오류 없이** 멈췄다. 로깅 대상을 옛 폴더 이름으로 지정해 뒀기 때문이다. 컴파일도 테스트도 통과해서 요청을 직접 보내 보고서야 알았다. 대상을 새 구조에 맞게 고치고, 모든 모듈의 로깅을 확인하는 `LogAspectTest` 5개를 추가했다.

---

## 5. 2주차 후속 수정

### 5-1. 배포 직후 옛 캐시 때문에 나는 500 (PR #9)

Redis 캐시에는 값과 함께 클래스 이름이 저장된다. 패키지를 옮기면 클래스 이름이 바뀌므로, 새 코드가 옛 캐시를 읽지 못하고 500을 낸다. 캐시가 만료될 때까지 **최대 2시간 20분** 이어지는 것을 재현했다.

```mermaid
flowchart TD
  subgraph BEFORE["수정 전"]
    direction LR
    A1["새 코드"] -->|"schedule::1 읽기"| A2["옛 클래스 이름이 든 값"]
    A2 --> A3["500 에러<br/>만료될 때까지 반복"]
  end
  subgraph AFTER["수정 후"]
    direction LR
    B1["새 코드"] -->|"schedule::v2::1 읽기"| B2["캐시 없음"]
    B2 --> B3["DB에서 조회<br/>새 캐시 저장 · 200"]
  end
  BEFORE ~~~ AFTER
```

- 캐시 이름은 그대로라 Grafana 지표 이름도 바뀌지 않을 것으로 본다. 지표 출력을 직접 조회해 보지는 않았다.
- 로그인 토큰(`refresh:*`, `blacklist:*`)은 영향이 없다.
- 배포 직후 캐시가 한 번 비어 DB 조회가 잠깐 늘어난다.
- 앞으로 캐시하는 클래스의 이름이나 필드가 호환되지 않게 바뀌면 `CACHE_KEY_VERSION`을 올린다.

### 5-2. 로그아웃한 토큰으로 내 정보를 조회하면 500 (PR #8)

`/api/auth/` 아래 주소는 로그인 없이도 컨트롤러까지 도달한다. 사용자 번호가 비어 있는 채로 DB를 조회하다가 500이 났다. 로그아웃한 토큰뿐 아니라 토큰이 없거나, 만료됐거나, 깨진 경우도 같았다.

```mermaid
flowchart LR
  R["GET /api/auth/me"] --> F{"토큰이 유효한가?"}
  F -->|"유효"| OK["200<br/>내 정보"]
  F -->|"로그아웃 · 없음 · 만료 · 손상"| N["사용자 번호 없음"]
  N -->|"수정 전"| E5["500"]
  N -->|"수정 후"| E4["401<br/>UNAUTHORIZED"]
```

- 로그인이 필요한 다른 API도 점검했고, 원래부터 401을 돌려주고 있었다.
- 프론트는 이 API를 쓰지 않아 고칠 것이 없다.
- 나중에 첫 화면에서 이 API를 쓰게 되면 **accessToken이 있을 때만** 호출해야 한다. 그러지 않으면 401 → 로그아웃 처리 → 새로고침이 무한히 반복된다.

---

## 6. 데이터베이스 구조

1~2주차에 업무 테이블의 구조는 바뀌지 않았다. 컬럼까지 적힌 ERD는 [ERD.md](./ERD.md)에 있다.

```mermaid
erDiagram
  REGION ||--o{ USER : "거주"
  REGION ||--o{ TRASH_DETAIL : "배출 요령"
  REGION ||--o{ DISPOSAL_SCHEDULE : "배출 일정"
  USER ||--o{ BOARD : "작성"
  USER ||--o{ FEEDBACK : "작성"
  TRASH_DETAIL ||--o{ FEEDBACK : "대상"
  BOARD ||--o{ BOARD_REPLY : "답변"
  FEEDBACK ||--o{ FEEDBACK_REPLY : "답변"
```

코드에서는 달라진 점이 있다. 아래 세 연결은 이제 상대 엔티티 대신 번호(`Long`)만 들고 있다. DB의 외래 키는 그대로다.

| 테이블 | 컬럼 |
|---|---|
| `trash_detail` | `region_id` |
| `disposal_schedule` | `region_id` |
| `feedback` | `detail_id` |

Flyway를 처음 적용하면 이력 테이블 `flyway_schema_history`가 하나 추가된다.

---

## 7. 테스트 현황

```mermaid
xychart-beta
  title "전체 테스트 개수"
  x-axis ["시작", "1주차 완료", "PR #6", "PR #7", "최종"]
  y-axis "개수" 0 --> 100
  bar [5, 37, 42, 59, 99]
```

| 테스트 | 개수 | 확인하는 것 | 주차 |
|---|---|---|---|
| `LoggedOutTokenTest` | 35 | 로그아웃·만료·손상 토큰의 응답 | 2 |
| `ErrorMappingTest` | 14 | 에러 상황별 상태 코드와 본문 | 1 |
| `AuthServiceTest` | 10 | 가입, 로그인, 로그아웃, 갱신 로직 | 2 |
| `SmokeTest` | 8 | 주요 API와 캐시 | 1 |
| `LogAspectTest` | 5 | 모든 모듈의 요청 로그 | 2 |
| `CacheKeyVersionTest` | 5 | 옛 캐시가 있어도 정상 응답 | 2 |
| `RefreshLockTest` | 4 | 락 소유자 검증, 동시 요청 | 1 |
| `FlywayMigrationTest` | 4 | DB 이력과 기준 데이터 | 1 |
| `ArchitectureTest` | 4 | 모듈 경계 규칙 | 2 |
| `ListQueryCountTest` | 3 | 목록 쿼리 수 | 2 |
| `MainConfigSecretsTest` | 2 | 설정 파일에 비밀값이 없는지 | 1 |
| 기존 테스트 4종 | 5 | 인증, 지역, Redis 연결, 앱 기동 | 이전 |
| **합계** | **99** | 실패 0, 건너뜀 0 | |

합친 `pivot`(`2c1549a`)에서 로컬 MySQL과 Redis로 돌린 결과다. 운영 서버에서는 실행하지 않았다.

---

## 8. 남은 문제와 할 일

### 발견했지만 고치지 않은 문제

코드를 읽어 확인했고, 예전부터 있던 문제다.

- [ ] **보안**: 로그인하지 않아도 배출 일정을 저장할 수 있다 (`POST /api/schedules/save`)
- [ ] **보안**: 관리자용 피드백 목록을 일반 회원도 볼 수 있다 (`GET /api/feedbacks/admin`)
- [ ] 이미 로그아웃한 토큰으로 다시 로그아웃하면 그 사이 새로 한 로그인이 끊길 수 있다 (재현은 안 함)
- [ ] Redis DB 번호 설정이 무시되고 항상 0번을 쓴다 (`RedisConfig`)

### 운영 배포 전에 할 일

`pivot`을 `main`에 합치기 전에 확인한다.

- [ ] 운영 DB 백업
- [ ] 운영 DB 구조를 `V1__baseline.sql`과 비교
- [ ] 운영에서 손으로 고친 배출 일정·요령이 있는지 확인 (덮어써짐)
- [ ] EC2 `.env`에 `JWT_SECRET`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `GRAFANA_PASSWORD` 설정
- [ ] EC2 compose 파일의 이미지 이름 확인, `SPRING_SQL_INIT_MODE`·`SPRING_JPA_HIBERNATE_DDL_AUTO` 제거
- [ ] Docker Hub 계정이 `jaewon0009/recycle-app`에 push할 수 있는지 확인
- [ ] 에러 응답 정리 전의 Grafana 5xx 비율 캡처 (배포하면 이전 화면을 남길 수 없음)
- [ ] 운영 JWT 키가 Git 이력에 남은 옛 키와 같으면 교체. **배포를 기다리지 말고 되도록 빨리**

### 시작하지 않은 1~2주차 계획

- [ ] 데이터 파이프라인 D1: 배출자·운반자·처리자 마스터 데이터. 공공데이터포털 키와 카카오 또는 VWorld 키가 필요하다
- [ ] 데이터 파이프라인 D2: 거리 행렬과 배차 벤치마크. 키 없이 시작할 수 있다

---

## 9. 다음 단계 3주차

> [!note] 여기부터는 계획이다
> 아직 구현하지 않았다. 상세 설계는 [implementation-plan.md](./implementation-plan.md)의 4장에 있다.

3주차에는 **전자인계서**를 만든다. 폐기물이 배출자 → 운반자 → 처리자로 넘어갈 때마다 남기는 기록이다. 기존 게시판은 제거하고, 피드백은 계근 결과에 대한 이의제기(클레임)로 바꾸기로 했다.

### 전자인계서 상태 흐름

```mermaid
stateDiagram-v2
  [*] --> REQUESTED : 배출자가 수거 요청
  REQUESTED --> ASSIGNED : 배차
  ASSIGNED --> IN_TRANSIT : 운반자가 인수
  IN_TRANSIT --> RECEIVED : 입고 + 계근
  RECEIVED --> PROCESSED : 처리 완료
  REQUESTED --> CANCELLED : 취소
  ASSIGNED --> CANCELLED : 취소
  RECEIVED --> REJECTED : 반려
  PROCESSED --> [*]
  CANCELLED --> [*]
  REJECTED --> [*]
```

### 계근기 연동

```mermaid
flowchart LR
  SC["계근기 시뮬레이터"] -->|"MQTT QoS 1"| MQ["Mosquitto<br/>메시지 브로커"]
  MQ --> AP["app 구독자"]
  AP --> D{"운송 중인 인계서와<br/>1건만 일치?"}
  D -->|"예"| W["계근 기록 + 입고 처리"]
  D -->|"아니오"| H["보류<br/>관리자가 직접 연결"]
```

### 최종 목표 모듈

점선은 앞으로 만들 모듈 사이의 호출이다.

```mermaid
flowchart LR
  subgraph NOW["지금 있는 모듈"]
    direction TB
    auth2["auth"]
    region2["region"]
    catalog2["catalog"]
  end
  subgraph PLAN["추가할 모듈"]
    direction TB
    company["company<br/>사업장"]
    dispatch["dispatch<br/>배차"]
    manifest["manifest<br/>전자인계서"]
    weighing["weighing<br/>계근"]
    settlement["settlement<br/>정산"]
    tracking["tracking<br/>차량 위치"]
    dispatch -.->|"배차 확정"| manifest
    weighing -.->|"입고 처리"| manifest
    settlement -.->|"확정 중량"| weighing
  end
  NOW ~~~ PLAN
```

---

## 10. 면접 포인트

**"모듈러 모놀리스로 바꿨다고 했는데, 경계가 지켜지는지 어떻게 아나요?"**
ArchUnit 테스트가 검사합니다. 규칙마다 일부러 어겨서 실제로 실패하는 것까지 확인했습니다. 순환은 3개에서 0개, 모듈 간 의존은 37개에서 24개로 줄었습니다.

**"왜 모든 의존을 Port로 바꾸지 않았나요?"**
게시글 작성자 연관을 끊으면 이미 해결한 N+1이 되살아날 수 있었습니다. 그래서 연관 3개를 예외로 남기고, 더 늘어나면 테스트가 실패하게 했습니다.

**"리팩터링 후 기능이 그대로인지 어떻게 확인했나요?"**
같은 요청 57개를 전후 버전에 보내 응답과 쿼리 수를 비교했습니다. 이 과정에서 테스트로는 드러나지 않던 로깅 중단도 찾았습니다.

**"패키지만 옮겼는데 왜 장애 위험이 있었나요?"**
Redis 캐시에 클래스 이름이 저장돼 있어서 새 코드가 옛 캐시를 읽지 못했습니다. 배포 전에 재현했고, 키에 버전을 붙여 옛 캐시를 읽지 않게 했습니다.

**"락을 걸었는데 왜 문제가 있었나요?"**
락이 만료된 뒤 끝난 요청이 다른 요청의 락을 지웠습니다. 락마다 다른 UUID를 넣고, 비교와 삭제를 Lua 스크립트로 한 번에 처리했습니다.

---

## 관련 문서

- [week1-foundation.md](./week1-foundation.md): 1주차 상세
- [implementation-plan.md](./implementation-plan.md): 주차별 계획
- [pivot-logistics.md](./pivot-logistics.md): 주제를 바꾼 이유와 설계
- [ERD.md](./ERD.md): DB 컬럼 상세
- [ops.md](./ops.md): 운영과 장애 기록

이 문서는 PR #1~#9의 본문, `pivot`의 파일 목록, 위 문서들을 바탕으로 정리했다.
