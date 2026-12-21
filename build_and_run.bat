@echo off
chcp 65001 >nul
echo === Bien dich du an VKU HLS Streaming Java ===
if not exist out mkdir out
javac -encoding UTF-8 -d out src\vn\edu\vku\hls\model\*.java src\vn\edu\vku\hls\data\*.java src\vn\edu\vku\hls\rmi\*.java src\vn\edu\vku\hls\service\*.java src\vn\edu\vku\hls\server\*.java src\vn\edu\vku\hls\client\*.java
if errorlevel 1 (
    echo [LOI] Bien dich that bai! Kiem tra JDK 17+ da duoc them vao PATH chua.
    pause
    exit /b 1
)

echo.
echo Chon thanh phan can chay:
echo   [1] Khoi dong HLS Streaming Server (HTTP 8000, RMI 1099, Multicast 239.1.1.1:4446)
echo   [2] Mo Admin RMI Client (Java Swing GUI)
echo   [3] Chay Multicast Discovery Client (Console)
set /p choice=Nhap lua chon (1/2/3):

if "%choice%"=="1" java -cp out vn.edu.vku.hls.server.ServerMain
if "%choice%"=="2" java -cp out vn.edu.vku.hls.client.AdminRmiClient
if "%choice%"=="3" java -cp out vn.edu.vku.hls.client.MulticastDiscoveryClient
