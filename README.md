<div align="center">

# 토모찌 (Tomochi)

책상 위 말랑한 작업 친구

[![CI](https://github.com/jinnieusLab/tomochi-server/actions/workflows/ci.yml/badge.svg)](https://github.com/jinnieusLab/tomochi-server/actions/workflows/ci.yml)

[tomochi.dev](https://tomochi.dev) · macOS 13 이상

</div>

![토모찌 랜딩 첫 화면](docs/images/landing-hero.png)

토모찌는 맥 화면 구석에 펫을 띄워 두는 메뉴 막대 앱입니다. 펫을 누르며 쉬고, 친구와 작업 상태를 공유하고, 하루 동안 함께한 시간을 기록합니다.

이 레포는 토모찌의 Spring Boot 백엔드입니다. 맥 앱은 `tomochi-macos`, 랜딩 페이지는 `tomochi-web` 레포에 있습니다.

## 소개

### 하루 기록

키보드·마우스 입력이 있는 동안을 작업 시간으로 기록합니다. 메뉴 막대 팝오버에서 오늘 시간과 30분 단위 시간대 띠를 볼 수 있습니다.

![내 프로필의 하루 기록](docs/images/landing-today.png)

### 펫과 계절 장식

16×16 픽셀 펫 6종(초코, 버터, 호빵, 샤베, 땅콩, 벌꿀집) 중 하나를 고릅니다. 펫을 누르면 눌렸다가 튀어 오르는 애니메이션과 소리가 나오고, 캐릭터마다 효과가 조금씩 다릅니다. 계절 장식은 기간 안에 1시간 이상 작업하면 받을 수 있습니다.

![펫 6종과 계절 장식](docs/images/landing-family.png)

### 친구

- 친구의 작업 중/쉬는 중 상태와 고른 아이콘 표시
- 친구 펫을 누르면 친구에게 "꾹" 알림 전송
- 친구 프로필에 같은 시간에 작업한 날을 잔디로 표시 (겹친 시간에 따라 4단계)
- 친구가 작업을 시작하면 친구 펫이 내 화면에 잠시 나타남
- 초대 링크로 친구 추가, 최대 20명

순위나 경쟁 요소는 넣지 않았습니다.

![꾹 알림과 함께한 날 잔디](docs/images/landing-together.png)

### 개인정보와 방해 최소화

- 입력 내용, 앱 이름, 창 제목은 수집하지 않고 마지막 입력 시각만 사용
- 전체 화면·화면 공유 중에는 펫 숨김
- 소리는 사용자가 펫을 누를 때만 재생

내려받기와 설치 방법은 [tomochi.dev](https://tomochi.dev)를 참고해 주세요.

## 주요 기능 (서버)

| 기능 | 내용 |
| --- | --- |
| 로그인 | Google·GitHub OAuth2 + PKCE, JWT 액세스·리프레시 토큰 ([docs/oauth.md](docs/oauth.md)) |
| 작업 기록 | 작업 구간 원본 저장, 조회 시 합집합으로 하루·주간 시간 계산 ([설계 결정 0001](docs/decisions/0001-activity-segment-storage.md)) |
| 접속 상태 | 작업 중/쉬는 중 상태와 아이콘을 Redis에 저장, WebSocket으로 친구에게 전송 ([docs/realtime.md](docs/realtime.md)) |
| 친구 | 초대 코드, 숨기기, 끊기 |
| 꾹 | 전송, 앱이 꺼져 있던 동안 받은 꾹은 다음 실행 때 전달 |
| 함께한 날 | 두 사람의 작업 구간 겹침을 날짜별로 집계 (잔디, 오늘의 토모다찌) |

## 기술 스택

![Java](https://img.shields.io/badge/Java_21-ED8B00?style=flat-square&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot_4.1-6DB33F?style=flat-square&logo=springboot&logoColor=white)
![Spring Security](https://img.shields.io/badge/Spring_Security-6DB33F?style=flat-square&logo=springsecurity&logoColor=white)
![JWT](https://img.shields.io/badge/JWT-000000?style=flat-square&logo=jsonwebtokens&logoColor=white)
![WebSocket](https://img.shields.io/badge/WebSocket-010101?style=flat-square)
![Gradle](https://img.shields.io/badge/Gradle-02303A?style=flat-square&logo=gradle&logoColor=white)

![MySQL](https://img.shields.io/badge/MySQL_8.4-4479A1?style=flat-square&logo=mysql&logoColor=white)
![Redis](https://img.shields.io/badge/Redis_8-FF4438?style=flat-square&logo=redis&logoColor=white)
![Flyway](https://img.shields.io/badge/Flyway-CC0200?style=flat-square&logo=flyway&logoColor=white)

![JUnit5](https://img.shields.io/badge/JUnit_5-25A162?style=flat-square&logo=junit5&logoColor=white)
![Testcontainers](https://img.shields.io/badge/Testcontainers-291A3F?style=flat-square)
![k6](https://img.shields.io/badge/k6-7D64FF?style=flat-square&logo=k6&logoColor=white)
![Swagger](https://img.shields.io/badge/springdoc_OpenAPI-85EA2D?style=flat-square&logo=swagger&logoColor=black)

![Docker](https://img.shields.io/badge/Docker_Compose-2496ED?style=flat-square&logo=docker&logoColor=white)
![GitHub Actions](https://img.shields.io/badge/GitHub_Actions-2088FF?style=flat-square&logo=githubactions&logoColor=white)
![Nginx](https://img.shields.io/badge/Nginx-009639?style=flat-square&logo=nginx&logoColor=white)
![AWS Lightsail](https://img.shields.io/badge/AWS_Lightsail-232F3E?style=flat-square)
![Prometheus](https://img.shields.io/badge/Prometheus-E6522C?style=flat-square&logo=prometheus&logoColor=white)
![Grafana](https://img.shields.io/badge/Grafana-F46800?style=flat-square&logo=grafana&logoColor=white)

## 실행

```bash
cp .env.example .env
docker compose up -d
./gradlew bootRun
```

- `docker compose up -d`로 MySQL(3307)·Redis(6380) 실행. 로컬에 설치된 MySQL·Redis와 포트가 겹치지 않게 설정
- 스키마 변경은 Flyway(`src/main/resources/db/migration`)로만. Hibernate는 `validate`만 수행
- 테스트는 Testcontainers로 MySQL·Redis를 띄우므로 Docker 실행 필요 (`./gradlew test`)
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
- 출시할 때 `develop` → `main` 릴리스 PR

## 설정

| 파일 | 내용 |
| --- | --- |
| `application.yml` | 공통 설정 |
| `application-{local,dev,prod}.yml` | 프로필별 설정 |
| `.env` | 로컬 비밀값. 커밋하지 않고 `.env.example`에 키 이름만 기록 |

비밀값(DB 비밀번호, JWT 키, OAuth 시크릿)은 환경 변수로만 주입합니다. 레포를 public으로 전환할 예정이라 커밋 히스토리에도 남기지 않습니다.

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
