# Dev 배포

VPS 1대에 Docker Compose로 앱·MySQL·Redis·Nginx·certbot·Prometheus·Grafana를 띄워요. 모니터링은 [monitoring.md](monitoring.md)에 있어요.

```text
GitHub Actions ─ CI 통과 ─▶ 이미지 빌드 ─▶ GHCR ──pull──┐
              └──────────── SSH ─▶ VPS: deploy.sh ──────┘
VPS:  Nginx(80, 443) ─▶ app:8080 ─▶ mysql:3306, redis:6379   (밖으로는 Nginx만 열림)
```

| 파일 | 하는 일 |
| --- | --- |
| `Dockerfile` | `bootJar`로 만든 jar를 레이어로 풀어 실행 이미지로 |
| `deploy/docker-compose.yml` | VPS에서 띄우는 전체 구성 |
| `deploy/nginx/templates/default.conf.template` | HTTPS, http→https, WebSocket, `/actuator` 막기 |
| `deploy/init-letsencrypt.sh` | 처음 한 번 인증서 발급 |
| `deploy/deploy.sh` | 새 이미지 받아 다시 띄우기 (Actions가 실행) |
| `.github/workflows/ci.yml` | 빌드·테스트 → (develop push일 때) 이미지 → 배포 |

## 왜 이렇게

- **CI와 배포를 한 워크플로로 돌려요.** `build → image → deploy`를 `needs`로 이어서 커밋 체크에 배포까지 한 번에 보여요. 따로 둔 `workflow_run` 배포는 기본 브랜치(main)의 워크플로 파일로 돌아서 develop에서 고친 배포 설정이 바로 반영되지 않았어요. 이미지에는 테스트를 통과한 그 jar를 그대로 넣어요.
- **이미지는 Actions에서 만들어요.** 작은 VPS에서 Gradle 빌드를 돌리면 메모리가 모자라고 배포 중 서비스가 느려져요. VPS는 이미지를 받기만 해요.
- **태그는 커밋 해시(`sha-1a2b3c4`)로 남겨요.** 문제가 생기면 `IMAGE_TAG=sha-이전커밋 ./deploy.sh`로 되돌려요. `deploy.sh`는 배포한 이미지에 서버의 `dev` 태그도 옮겨 붙여서, `.env`의 `IMAGE_TAG=dev`로 손으로 `docker compose up`을 해도 마지막으로 배포한(되돌린) 이미지가 떠요. 옮기지 않으면 서버에 예전에 받아 둔 `dev` 이미지로 돌아가요 (#103).
- **레지스트리 로그인은 배포할 때만 해요.** 실행마다 새로 주는 `GITHUB_TOKEN`으로 로그인하고 바로 로그아웃해서, VPS에 오래 쓰는 토큰을 두지 않아요.
- **비밀값은 VPS의 `deploy/.env`에만 있어요.** 레포와 Actions 로그에는 남지 않아요.
- **컨테이너마다 메모리 상한(`mem_limit`)을 둬요.** 상한이 없으면 JVM이 `MaxRAMPercentage=75`로 호스트 메모리의 75%를 힙으로 잡아서 MySQL·Redis가 밀려나요.

## 메모리 상한

Dev 서버는 Lightsail 서울 2GB(vCPU 2, swap 2GB)예요. **잰 값이 있는 건 앱 힙뿐이에요** ([부하 테스트](load-test.md) 4,000명). 부하 테스트는 컨테이너 메모리를 재지 않아서, 나머지는 2GB 안에 들어가도록 정한 추정값이에요. 첫 배포 뒤 실서버 부하 테스트에서 `docker stats`로 최대 사용량을 재서 다시 맞춰요.

| 컨테이너 | 상한 | 근거 |
| --- | --- | --- |
| app | 768MB | 힙은 `-Xmx448m`로 고정. 부하 테스트에서 힙 정상 110~140MB, 최대 360MB. 75%(576MB)를 쓰면 메타스페이스·스레드까지 768MB를 넘을 수 있어서 직접 정했어요 |
| mysql | 448MB | 추정값. `performance_schema`를 끄고 버퍼 풀은 기본 128MB. 부하 테스트는 768MB 상한으로 돌렸고 사용량은 재지 않았어요 |
| redis | 128MB | 추정값. 접속 상태·이벤트만 두어 작아요. 부하 테스트는 256MB 상한으로 돌렸고 사용량은 재지 않았어요 |
| prometheus | 256MB | 측정 전 (보관 15일) |
| grafana | 192MB | 측정 전 |
| nginx | 64MB | 측정 전 |
| certbot | 128MB | 측정 전 (갱신할 때 Python이 잠깐 올라와요) |
| **합계** | **약 1.9GB** | 상한이라 평소 사용량은 이보다 적을 거예요(측정 전). 상한에 닿으면 컨테이너는 상한만큼 swap을 더 쓰다가(`memswap_limit` 기본값), 그것도 넘으면 OOM으로 다시 시작돼요 |

사용자가 늘어 메모리가 모자라면 스냅샷을 떠서 4GB 요금제로 옮기고, 상한을 다시 키워요.

## 처음 한 번 준비하기

### 1. VPS

- Ubuntu 24.04, 메모리 2GB 이상 + swap 2GB. 지금 Dev는 Lightsail 서울 2GB($12/월)예요.

```bash
# 앞 단계가 모두 성공했을 때만 fstab에 넣어요 (재부팅 후에도 유지)
sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile && sudo swapon /swapfile \
  && { grep -q '^/swapfile ' /etc/fstab || echo "/swapfile none swap sw 0 0" | sudo tee -a /etc/fstab; }
echo "vm.swappiness=10" | sudo tee /etc/sysctl.d/99-swap.conf && sudo sysctl -p /etc/sysctl.d/99-swap.conf
```

- 방화벽은 22, 80, 443만 열어요.
- Docker Engine과 Compose 플러그인 설치: https://docs.docker.com/engine/install/ubuntu/
- 배포용 사용자를 만들고 docker 그룹에 넣어요.

```bash
sudo adduser --disabled-password deploy
sudo usermod -aG docker deploy
```

### 2. SSH 키 (내 맥에서)

```bash
ssh-keygen -t ed25519 -f ~/.ssh/tomochi_deploy -C "github-actions-deploy"
```

공개 키(`~/.ssh/tomochi_deploy.pub`)를 VPS의 `/home/deploy/.ssh/authorized_keys`에 넣어요.

### 3. 도메인

대표 도메인(`api.도메인`)의 A 레코드를 VPS IP로 잡아요. 같은 서버로 받을 다른 도메인이 있으면 그것도 같은 IP로 잡아요.

### 4. VPS에 배포 폴더와 `.env`

```bash
scp -r deploy/docker-compose.yml deploy/deploy.sh deploy/init-letsencrypt.sh deploy/nginx deploy/monitoring deploy/.env.example deploy@VPS_IP:~/tomochi/
ssh deploy@VPS_IP
cd ~/tomochi && cp .env.example .env && chmod 600 .env
```

`.env`의 `DOMAIN`(대표 도메인), `DOMAIN_ALIASES`(다른 도메인, 없으면 비움), `CERTBOT_EMAIL`, DB 비밀번호를 채워요. 비밀번호는 `openssl rand -base64 24`로 만들어요.

### 5. 인증서

```bash
STAGING=1 ./init-letsencrypt.sh   # 시험용으로 먼저 확인
./init-letsencrypt.sh             # 진짜 인증서
```

### 6. GitHub 설정

Settings → Environments에서 `dev` 환경을 만들고 Secrets를 넣어요.

| 이름 | 값 |
| --- | --- |
| `DEV_SSH_HOST` | VPS IP 또는 도메인 |
| `DEV_SSH_USER` | `deploy` |
| `DEV_SSH_KEY` | `~/.ssh/tomochi_deploy` (개인 키) 내용 |
| `DEV_SSH_KNOWN_HOSTS` | 내 맥에서 `ssh-keyscan VPS_IP` 결과 |

마지막으로 Settings → Variables에 `DEPLOY_DEV_ENABLED` = `true`를 넣으면 다음 develop 머지부터 배포가 돌아요. 이 변수가 없으면 배포 워크플로는 건너뛰어요.

## 확인

```bash
curl -I https://api.도메인/v3/api-docs   # 200
curl -I http://api.도메인/               # 301 → https
curl -I https://api.도메인/actuator      # 404 (밖에서 막힘)
```

## 도메인 바꾸기 (dev-api → api)

서버는 한 대로 운영해요(비용). 맥 앱은 `api.도메인`만 보고, 서버를 옮기거나 나눌 때는 DNS만 바꿔요. 이미 배포된 앱은 회수할 수 없어서 주소를 앱에 박아 두면 이사할 때마다 업데이트를 강제해야 하기 때문이에요.

- **도메인 여러 개를 한 서버로 받아요.** Nginx `server_name`에 `DOMAIN`과 `DOMAIN_ALIASES`를 함께 두고, 인증서 하나(SAN)에 모두 넣어요. 인증서 폴더 이름은 `DOMAIN`이에요.
- **OAuth 콜백은 `DOMAIN` 하나로 고정해요.** GitHub OAuth 앱은 콜백 주소를 하나만 받아서, 요청 도메인을 따라가면 별칭 도메인의 GitHub 로그인이 막혀요. 로그인 중 상태는 세션이 아니라 Redis(`state` 키)에 있어서 시작한 도메인과 콜백 도메인이 달라도 이어져요 ([oauth.md](oauth.md)).

`dev-api`로 띄운 서버를 옮길 때는 이 순서로 해요. 지금 Nginx가 80 포트의 유일한 서버라 새 도메인의 인증서 확인 요청도 받아 줘요.

1. Cloudflare에서 `api` A 레코드를 VPS IP로 잡아요.
2. Google 콘솔에서 승인된 리디렉션 URI에 `https://api.도메인/api/v1/auth/oauth2/callback/google`을 추가해요.
3. VPS에서 새 인증서를 받아요 (`.env`를 바꾸기 전에).

   ```bash
   cd ~/tomochi
   docker compose run --rm --entrypoint "certbot certonly --webroot -w /var/www/certbot \
     --cert-name api.도메인 -d api.도메인 -d dev-api.도메인 \
     --email 메일 --agree-tos --no-eff-email --non-interactive" certbot
   ```

4. `.env`를 바꾸고 앱과 Nginx를 다시 띄워요.

   ```bash
   # DOMAIN=api.도메인
   # DOMAIN_ALIASES=dev-api.도메인
   docker compose up -d app nginx
   ```

5. GitHub OAuth 앱의 Authorization callback URL을 `https://api.도메인/api/v1/auth/oauth2/callback/github`로 바꿔요. 4와 5 사이에는 GitHub 로그인만 잠깐 실패해요.
6. [확인](#확인)의 `curl`을 `api`와 `dev-api` 둘 다로 돌리고, 맥 앱으로 Google·GitHub 로그인을 해 봐요.
7. 옛 인증서를 지워요: `docker compose run --rm --entrypoint "certbot delete --cert-name dev-api.도메인" certbot`

`dev-api`를 더 받지 않으려면 `DOMAIN_ALIASES`를 비우고 3번에서 `-d dev-api.도메인`을 빼요. 나중에 서버를 나누면 `dev-api`는 개발 서버 이름으로 다시 써요.

## Dev DB 보기 (DataGrip)

MySQL은 서버 안(`127.0.0.1:3306`)에만 열려 있어요. 밖에서는 못 붙고, SSH 터널로만 들어가요.

| 탭 | 항목 | 값 |
| --- | --- | --- |
| SSH/SSL | Use SSH tunnel | 서버 IP, 포트 22, 사용자 `ubuntu` |
| SSH/SSL | Authentication type | OpenSSH config and authentication agent (`ssh-add`로 키체인에 넣은 개인 키) |
| General | Host / Port | `localhost` / `3306` |
| General | User / Password / Database | 서버 `.env`의 `DB_USERNAME` / `DB_PASSWORD` / `DB_NAME` |

- 배포용 키(`tomochi_deploy`)는 Actions 전용이라 사람은 쓰지 않아요.
- 조회만 해요. 손으로 데이터를 바꾸면 앱 상태(Redis 등)와 어긋날 수 있어요.
