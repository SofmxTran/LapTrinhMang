#!/usr/bin/env bash
set -e
mkdir -p out
find src -name "*.java" > sources.txt
javac -encoding UTF-8 -d out @sources.txt
rm -f sources.txt

MODE="${1:-server}"
case "$MODE" in
  server)    java -cp out vn.edu.vku.hls.server.ServerMain ;;
  admin)     java -cp out vn.edu.vku.hls.client.AdminRmiClient ;;
  discovery) java -cp out vn.edu.vku.hls.client.MulticastDiscoveryClient ;;
  *) echo "Sử dụng: ./build_and_run.sh [server|admin|discovery]" ;;
esac
