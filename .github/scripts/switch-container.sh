# Sourced by the deployment workflows after building the image and defining run_container.
ROLLBACK_CONTAINER="${CONTAINER_NAME}-rollback"
LABEL_FORMAT='{{index .Config.Labels "com.safemedi.identity-schema"}}'
CONTAINER_ID_FORMAT='{{.Id}}'

wait_for_health() {
  for attempt in $(seq 1 60); do
    if curl --fail --silent --max-time 2 "$HEALTH_URL" >/dev/null; then
      return 0
    fi
    sleep 2
  done
  return 1
}

if docker container inspect --format="$CONTAINER_ID_FORMAT" "$CONTAINER_NAME" >/dev/null 2>&1; then
  if docker container inspect --format="$CONTAINER_ID_FORMAT" "$ROLLBACK_CONTAINER" >/dev/null 2>&1; then
    echo "Both deployment containers exist. Resolve the interrupted deployment before retrying."
    exit 1
  fi
  docker rename "$CONTAINER_NAME" "$ROLLBACK_CONTAINER"
fi

if docker container inspect --format="$CONTAINER_ID_FORMAT" "$ROLLBACK_CONTAINER" >/dev/null 2>&1; then
  docker stop "$ROLLBACK_CONTAINER" >/dev/null
  HAS_ROLLBACK_CONTAINER=true
else
  HAS_ROLLBACK_CONTAINER=false
fi

if run_container "$IMAGE_TAG" && wait_for_health; then
  if [ "$HAS_ROLLBACK_CONTAINER" = true ]; then
    docker rm "$ROLLBACK_CONTAINER" >/dev/null
  fi
  docker image prune -af --filter "until=168h"
  exit 0
fi

if docker container inspect --format="$CONTAINER_ID_FORMAT" "$CONTAINER_NAME" >/dev/null 2>&1; then
  docker logs --tail 150 "$CONTAINER_NAME" || true
  docker stop "$CONTAINER_NAME" >/dev/null
  docker rm "$CONTAINER_NAME" >/dev/null
fi

if [ "$HAS_ROLLBACK_CONTAINER" = true ]; then
  EXPECTED_SCHEMA="$(docker container inspect --format="$LABEL_FORMAT" "$ROLLBACK_CONTAINER")"
  EXPECTED_SCHEMA="${EXPECTED_SCHEMA:-$LEGACY_SCHEMA}"
  PREVIOUS_DB_URL="$(docker container inspect --format='{{range .Config.Env}}{{if eq (index (split . "=") 0) "DB_URL"}}{{println (slice . 7)}}{{end}}{{end}}' "$ROLLBACK_CONTAINER")"

  if [ "$PREVIOUS_DB_URL" = "$DB_URL" ] && docker run --rm --network "$DOCKER_NETWORK" \
      -e DB_URL -e DB_USERNAME -e DB_PASSWORD \
      "$IMAGE_TAG" --check-rollback-schema "$EXPECTED_SCHEMA"; then
    docker rename "$ROLLBACK_CONTAINER" "$CONTAINER_NAME"
    docker start "$CONTAINER_NAME" >/dev/null
    if wait_for_health; then
      echo "Previous container restored and healthy."
    else
      echo "Previous container restarted but did not pass its health check."
    fi
  else
    echo "Could not confirm database compatibility. Previous container preserved and stopped for manual recovery."
  fi
fi

exit 1
