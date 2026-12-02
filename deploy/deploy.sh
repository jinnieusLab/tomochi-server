#!/usr/bin/env bash
# 새 이미지를 받아 다시 띄워요. GitHub Actions가 SSH로 실행해요.
#   IMAGE_TAG=sha-1a2b3c4 ./deploy.sh
set -euo pipefail
cd "$(dirname "$0")"

export IMAGE_TAG="${IMAGE_TAG:-dev}"
echo "▶ ghcr.io/jinnieuslab/tomochi-server:$IMAGE_TAG 배포"

# 바인드 마운트 폴더를 먼저 만들어요. Docker가 만들면 root 소유라 init-letsencrypt.sh가 쓰지 못해요.
mkdir -p certbot/conf certbot/www

docker compose pull app
# 배포한 이미지에 dev 태그도 붙여요. .env의 IMAGE_TAG=dev로 손으로 다시 띄워도
# 마지막으로 배포한 이미지가 떠요 (붙이지 않으면 예전 dev 이미지로 돌아가요).
if [ "$IMAGE_TAG" != "dev" ]; then
  docker tag "ghcr.io/jinnieuslab/tomochi-server:$IMAGE_TAG" ghcr.io/jinnieuslab/tomochi-server:dev
fi
docker compose up -d --remove-orphans
docker image prune -f > /dev/null

docker compose ps
