# Đồ án Lập trình Mạng (Đề số 57) — Hệ thống HTTP Live Streaming (HLS) bằng Java

Dự án được xây dựng thuần **JDK 17+** (không dùng framework hay thư viện JAR bên ngoài), tích hợp đầy đủ các kiến thức cốt lõi của môn Lập trình Mạng tại VKU (Bài 1 đến Bài 9):

- **Bài 1 & Bài 4 (TCP Socket đa tuyến):** Tự cài đặt HTTP Server trên nền `java.net.ServerSocket` theo mô hình **Dispatcher Thread + Worker Thread Pool (24 luồng)**.
- **Bài 3 & Bài 9 (Kiến trúc 3 lớp & SOA):** Phân tách rõ Presentation Tier (Web Player & Java Swing Admin GUI), Business/Service Tier (HTTP, Transcoding, Multicast, RMI), và Data Tier (`VideoRepository` JSON + `ReadWriteLock`).
- **Bài 5 & Bài 6 (UDP & Multicast):** Quảng bá thông tin Server và sự kiện video mới vào nhóm `239.1.1.1:4446` (RFC 2365) bằng `MulticastSocket`.
- **Bài 7 (Giao thức HTTP/1.1):** Hỗ trợ `GET`, `HEAD`, `POST` (upload video tối đa **5 GiB**, streaming ra đĩa qua `multipart/form-data` hoặc raw binary), `DELETE`, `OPTIONS` (CORS), Conditional GET (`If-Modified-Since` / `If-None-Match` → `304 Not Modified`), `503 Service Unavailable`.
- **Bài 8 (Java RMI & Callback):** Quản trị từ xa (`AdminRmiClient`) xem danh sách client/video, tạm dừng/khôi phục streaming, kích hoạt convert và nhận thông báo sự kiện thời gian thực qua cơ chế Callback.
- **Đề 57 (HLS + ABR):** Gọi FFmpeg tạo các mức chất lượng video đến **2160p (4K)** theo độ phân giải nguồn: 480p, 720p, 1080p, 1440p (2K) và 2160p. Hỗ trợ upload nhạc và đóng gói HLS audio AAC. Mức video cao hơn nguồn sẽ không được tạo. Hệ thống sinh `master.m3u8` (RFC 8216) và phát bằng `hls.js v1.7.5`.

## Yêu cầu môi trường
- **JDK 17 trở lên** (`javac`, `java` trên `PATH`).
- **FFmpeg & FFprobe** trên `PATH` để chuyển đổi video/nhạc sang HLS và xác định độ phân giải nguồn.

## Cách biên dịch và chạy nhanh

### Windows
Chạy `build_and_run.bat`, chọn `1` để mở Server, sau đó chạy thêm cửa sổ mới chọn `2` (Admin RMI GUI) hoặc `3` (Multicast Discovery).

### Linux / macOS
```bash
chmod +x build_and_run.sh
./build_and_run.sh server
./build_and_run.sh admin
./build_and_run.sh discovery
```

### Thủ công
```bash
mkdir -p out
javac -encoding UTF-8 -d out $(find src -name "*.java")
java -cp out vn.edu.vku.hls.server.ServerMain --port 8000 --rmi-port 1099 --input input.mp4
```

Đặt sẵn một video mẫu tên `input.mp4` ở thư mục gốc để Server tự động chuyển đổi lần đầu, hoặc mở trình duyệt tại `http://localhost:8000` và upload trực tiếp qua tab **Tải lên & Chuyển đổi**. Video 2K/4K sẽ có các mức phát tương ứng trong danh sách chất lượng; tốc độ mã hóa và phát thực tế còn phụ thuộc phần cứng, trình duyệt và băng thông.

## Hướng dẫn tải dự án và chạy lần đầu

### 1. Tải và giải nén mã nguồn

Tải file ZIP của dự án từ trang lưu trữ mã nguồn (hoặc dùng Git để clone kho mã), sau đó giải nén toàn bộ thư mục. Mở Terminal/Command Prompt ngay tại thư mục có `build_and_run.bat` và `build_and_run.sh`. Không chạy chương trình chỉ từ thư mục `src`: các thư mục `static`, `data` và `uploads` cần nằm cạnh thư mục `src`.

### 2. Cài phần mềm cần thiết

- **Java JDK 17 trở lên:** cần cả `java` và `javac`; chỉ cài JRE là chưa đủ để biên dịch. Có thể tải JDK từ [Eclipse Temurin](https://adoptium.net/temurin/releases/).
- **FFmpeg và FFprobe:** cần cài cả hai lệnh và thêm thư mục chứa chúng vào `PATH`. Tải hướng dẫn từ [trang FFmpeg](https://ffmpeg.org/download.html); trên Windows hãy chọn bản build phù hợp với hệ điều hành.
- Sau khi cài, mở một cửa sổ Terminal mới và kiểm tra:

```text
java -version
javac -version
ffmpeg -version
ffprobe -version
```

Nếu một lệnh báo không tìm thấy, hãy sửa `PATH`, mở lại Terminal rồi kiểm tra lại trước khi chạy ứng dụng.

### 3. Biên dịch và khởi động Server

**Windows**

1. Nhấp đúp `build_and_run.bat`, hoặc chạy file này trong Command Prompt tại thư mục dự án.
2. Chọn `1` để biên dịch và khởi động HLS Server.
3. Chờ thông báo Server đang lắng nghe, rồi mở `http://localhost:8000` trong trình duyệt.

**Linux / macOS**

Mở Terminal tại thư mục dự án và chạy:

```bash
chmod +x build_and_run.sh
./build_and_run.sh server
```

Giữ cửa sổ Server mở trong lúc sử dụng. Lần đầu chạy, script sẽ biên dịch Java vào thư mục `out`; không cần tự tạo các file `.class`.

### 4. Tải video hoặc nhạc lên

Trong trang Web Player, mở tab tải lên, chọn tệp và bắt đầu tải. Giới hạn mỗi tệp là **5 GB**; cần chừa thêm dung lượng đĩa cho các segment HLS được tạo ra. Video được chuyển thành các mức chất lượng đến 2160p, nhưng chỉ những mức không cao hơn độ phân giải nguồn mới được tạo. Nhạc được đóng gói thành HLS audio AAC để phát bằng trình phát âm thanh. Định dạng nhạc cần được FFmpeg cài trên máy giải mã được.

Thông tin thư viện được lưu trong `data/videos.json`; các playlist và segment HLS được lưu trong `static/videos`. Sao lưu các dữ liệu này nếu muốn giữ thư viện khi chuyển máy hoặc cập nhật mã nguồn.

### Chạy trên máy khác trong cùng mạng LAN

Trên máy chạy Server, lấy địa chỉ LAN được in trong cửa sổ khởi động và mở `http://<địa-chỉ-LAN>:8000` từ máy khác cùng mạng. Nếu không truy cập được, kiểm tra firewall và cho phép kết nối TCP tới cổng HTTP (mặc định `8000`). Admin RMI sử dụng cổng `1099`; Multicast Discovery sử dụng UDP `4446`.

Chỉ nên dùng trên máy cá nhân hoặc mạng nội bộ đáng tin cậy; không chuyển tiếp các cổng của Server ra Internet công cộng.

### Chạy trên máy khác trong khác mạng LAN (dùng Cloudflared Tunnel)

Tải Cloudflared (bỏ qua nếu máy đã cài)
Mở CMD và chạy:

```bash
winget install -e --id Cloudflare.cloudflared
```

Tạo link public bằng Cloudflared Tunnel
Mở CMD và chạy: 

```bash
cloudflared tunnel --url http://localhost:8000
```

Cách kiểm tra: Chờ vài giây, trong log sẽ hiện ra một đường link dạng [https://xxxx-xxxx.trycloudflare.com](https://xxxx-xxxx.trycloudflare.com). Giữ nguyên cửa sổ PowerShell này không tắt.

Gửi link cho người khác truy cập:
Copy đường link [https://xxxx-xxxx.trycloudflare.com](https://xxxx-xxxx.trycloudflare.com) gửi cho máy khác để chạy.

3 lưu ý quan trọng khi host từ laptop:

Không tắt máy / không để sleep: Đóng laptop, mất mạng hoặc tắt một trong hai cửa sổ terminal (Java server / cloudflared) thì người ngoài sẽ mất kết nối ngay.

Link sẽ đổi mỗi lần chạy lại: Quick Tunnel cấp URL tạm thời; khi cần link cố định, bạn chuyển sang Cloudflare Tunnel có tên miền riêng như đã hướng dẫn ở trên.

Upload video 2K: Nên upload video nặng trực tiếp trên máy host (http://localhost:8000) rồi chia sẻ link Internet để người khác xem, vì file 2K rất dễ chạm giới hạn upload qua proxy của Cloudflare.

### Khắc phục lỗi thường gặp

- **`javac` không được nhận diện:** cài JDK 17+ và thêm thư mục `bin` của JDK vào `PATH`.
- **Server báo chưa có FFmpeg:** kiểm tra `ffmpeg -version` và `ffprobe -version`; đảm bảo cả hai dùng được từ Terminal, sau đó khởi động lại Server.
- **Cổng đã được sử dụng:** đóng chương trình khác đang dùng cổng `8000`/`1099`, hoặc chạy Server với cổng khác, ví dụ `java -cp out vn.edu.vku.hls.server.ServerMain --port 8080 --rmi-port 1100`. Khi đổi cổng, mở trang tại `http://localhost:8080`.
- **Tệp nhạc không phát hoặc báo lỗi manifest:** kiểm tra tệp gốc có giải mã được bằng FFmpeg không, rồi tải lại tệp để tạo playlist HLS mới. Chỉ đổi giao diện hoặc chọn lại bản ghi cũ không thể sửa playlist đã tạo lỗi trước đó.
