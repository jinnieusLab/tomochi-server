<div align="center">

# 토모찌 (Tomochi)

**책상 위 말랑한 작업 친구**

작업하다 힘들 때, 꾹 눌러보세요

[![CI](https://github.com/jinnieusLab/tomochi-server/actions/workflows/ci.yml/badge.svg)](https://github.com/jinnieusLab/tomochi-server/actions/workflows/ci.yml)

[tomochi.dev](https://tomochi.dev) · macOS 13 이상 · 무료

</div>

![토모찌 랜딩 첫 화면](docs/images/landing-hero.png)

맥 화면 구석에 사는 작은 말랑이입니다. 지치면 꾹 누르고, 친구와 같이 작업하고, 하루가 끝나면 함께한 시간이 남습니다.

이 레포는 토모찌의 **백엔드**입니다. 로그인, 함께한 시간 기록, 친구, 꾹, 실시간 상태, 둘이 함께한 시간 집계를 맡습니다.

## 토모찌 소개

### 켜 두기만 하면 되는 기록

화면 구석에 있다가 오늘 토모찌와 함께한 시간을 세어 둡니다. 메뉴 막대를 열면 그날의 시간과 시간대 띠로 하루를 돌아볼 수 있습니다.

![내 프로필의 하루 기록](docs/images/landing-today.png)

### 토모찌의 말랑이들

초코 · 버터 · 호빵 · 샤베 · 땅콩 · 벌꿀집, 16×16 픽셀 간식 말랑이 여섯 마리. 누르면 꾹 눌렸다가 뽁 튀어 오르고, 캐릭터마다 움직임과 소리가 다릅니다. 계절마다 장식이 열리고, 기간 안에 토모찌와 1시간을 함께하면 받습니다.

![말랑이 여섯 마리와 계절 장식](docs/images/landing-family.png)

### 친구와 함께

- **보여주기**: 친구가 작업 중인지 말랑이와 작은 아이콘으로 표시
- **반응하기**: 친구 말랑이를 꾹 누르면 친구에게 소리 없는 알림
- **남기기**: 같은 시간에 작업한 날이 친구 프로필에 잔디로 쌓임. 오래 겹칠수록 진하게

친구가 작업을 시작하면 친구 말랑이가 내 화면에 잠깐 놀러 옵니다. 초대 링크 하나로 바로 친구 추가. 순위와 경쟁은 없습니다.

![꾹 알림과 함께한 날 잔디](docs/images/landing-together.png)

### 조용함이 최우선

- 평소엔 내 펫 하나만, 작게
- 전체 화면·화면 공유 중에는 숨김
- 소리는 내가 누를 때만
- 키보드·마우스의 **마지막 입력 시각**만 확인. 입력 내용, 앱 이름, 창 제목은 읽지도 보내지도 않음

내려받기와 설치 안내는 [tomochi.dev](https://tomochi.dev)에 있습니다.

## 서버가 하는 일

| 기능 | 내용 |
| --- | --- |
| 로그인 | Google·GitHub OAuth2 + PKCE, JWT 액세스·리프레시 토큰 ([docs/oauth.md](docs/oauth.md)) |
| 함께한 시간 | 맥 앱이 보낸 작업 구간을 원본으로 저장하고 읽을 때 합집합으로 계산 ([설계 결정 0001](docs/decisions/0001-activity-segment-storage.md)) |
| 실시간 상태 | 작업 중/쉬는 중과 상태 아이콘을 Redis에 두고 WebSocket으로 친구에게 전달 ([docs/realtime.md](docs/realtime.md)) |
| 친구 | 초대 코드, 숨기기, 끊기 (최대 20명) |
| 꾹 | 친구에게 전송, 앱이 꺼져 있던 동안의 꾹은 켜질 때 한 번에 전달 |
| 함께한 날 | 두 사람의 작업 구간 겹침을 날짜별로 집계해 잔디와 "오늘의 토모다찌"에 사용 |

## 기술 스택

Spring Boot 4.1 · Java 21 · Gradle · Spring Security + JWT · Spring WebSocket · MySQL 8.4 · Redis 8 · Flyway · springdoc OpenAPI · JUnit 5 · Testcontainers · k6 · Docker Compose · GitHub Actions · Prometheus + Grafana

## 관련 레포

- `tomochi-macos`: Swift 맥 앱 (메뉴 막대 앱 + 데스크탑 펫)
- `tomochi-web`: 랜딩 페이지 [tomochi.dev](https://tomochi.dev)

## 실행

```bash
cp .env.example .env
docker compose up -d
./gradlew bootRun
```

- `docker compose up -d`로 MySQL(3307)·Redis(6380) 실행. 로컬에 설치된 MySQL·Redis와 포트가 겹치지 않게 설정
- 스키마 변경은 Flyway(`src/main/resources/db/migration`)로만. Hibernate는 `validate`만 수행
- 테스트는 Testcontainers로 MySQL·Redis를 띄우므로 Docker만 켜져 있으면 됨 (`./gradlew test`)
- 기본 프로필은 `local`. 다른 프로필은 `SPRING_PROFILES_ACTIVE=dev`처럼 환경 변수로 지정
- API 문서: http://localhost:8080/swagger-ui.html (`prod`에서는 비활성화)

## 문서

- [소셜 로그인 흐름과 OAuth 앱 등록](docs/oauth.md)
- [실시간 (WebSocket)](docs/realtime.md)
- [배포](docs/deploy.md)
- [모니터링·로그](docs/monitoring.md)
- [부하 테스트](docs/load-test.md)
- [데이터 보관·삭제](docs/data-retention.md)
- [설계 결정 0001: 작업 구간 저장 방식](docs/decisions/0001-activity-segment-storage.md)

## 배포

develop CI 통과 시 GitHub Actions가 서버에 배포 (`https://api.tomochi.dev`). 준비 방법은 [docs/deploy.md](docs/deploy.md) 참고.

## 브랜치

```text
feat/#12 ─┐
fix/#15  ─┼─ PR ─▶ develop ── CI 통과 ─▶ 서버 자동 배포
chore/#18┘            │
                      └─ 릴리스 PR ─▶ main (출시, 태그 v0.x.y)
```

- 이슈 하나 = 브랜치 하나(`{type}/#{이슈번호}`) = PR 하나. 브랜치는 `develop`에서 따고 PR도 `develop`으로
- 충분히 써 본 뒤 `develop` → `main` 릴리스 PR

## 설정

| 파일 | 내용 |
| --- | --- |
| `application.yml` | 공통 설정 |
| `application-{local,dev,prod}.yml` | 프로필별 설정 |
| `.env` | 로컬 비밀값. 커밋하지 않고 `.env.example`에 키 이름만 기록 |

비밀값(DB 비밀번호, JWT 키, OAuth 시크릿)은 환경 변수로만 주입합니다. 레포가 나중에 public으로 전환될 예정이라 커밋 히스토리에도 남기지 않습니다.

## 패키지 구조

도메인별로 나누고, 도메인 안에서 `controller` · `service` · `repository` · `domain` · `dto`로 구분합니다.

```text
com.tomochi
├── global      공통 설정, 예외 처리, 보안
├── auth        로그인, 토큰
├── user        내 정보
├── app         앱 최신 버전
├── activity    작업 구간, 하루 기록
├── presence    작업 중 상태
├── realtime    WebSocket 연결, 실시간 이벤트
├── friend      초대 코드, 친구 관계
├── squish      꾹
└── together    둘이 함께한 시간 집계
```
