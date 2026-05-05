# CapturePro — Chụp ảnh tự động từ Android về PC qua ADB

Hệ thống gồm 2 phần:
- **`Take_Picture_To_PC/`** — App Android chụp ảnh nền định kỳ
- **`Script_Pull_Picture/`** — Script Python tự động kéo ảnh về PC

---

## Yêu cầu

| Thứ | Yêu cầu |
|-----|---------|
| Android | API 21+ (Android 5.0 trở lên), có camera autofocus |
| PC | Python 3.x, ADB đã cài và có trong PATH |
| Kết nối | Cáp USB với USB Debugging bật, hoặc ADB over WiFi |

### Kiểm tra ADB
```bash
adb version
adb devices   # phải thấy thiết bị ở trạng thái "device"
```

---

## Phần 1 — App Android (`Take_Picture_To_PC`)

### Cài đặt

1. Mở Android Studio → **Open** → chọn thư mục `E:\MMO\Take_Picture_To_PC`
2. Chờ Gradle sync xong
3. Kết nối điện thoại qua USB, bật **USB Debugging**
4. Nhấn **Run** (▶) để build và cài lên máy

Hoặc build APK rồi cài tay:
```bash
cd E:\MMO\Take_Picture_To_PC
gradlew.bat assembleDebug
adb install app\build\outputs\apk\debug\app-debug.apk
```

### Cấp quyền

Lần đầu chạy app → nhấn **START** → app sẽ hỏi quyền **Camera** → chọn **Allow**.

### Sử dụng

| Nút | Chức năng |
|-----|-----------|
| **START** | Bắt đầu chụp ảnh nền liên tục |
| **STOP** | Dừng chụp |

- App chạy nền ngay cả khi tắt màn hình điện thoại
- Notification bar hiển thị trạng thái và số ảnh đã chụp
- Ảnh lưu tại: `/sdcard/Android/data/com.example.capturepro/files/captures/`

### Cấu hình (`config.json`)

File config mặc định nằm trong APK. Để tuỳ chỉnh, tạo file `config.json` rồi push lên:

```bash
adb push config.json /sdcard/Android/data/com.example.capturepro/files/config.json
```

Sau đó **STOP → START** lại trong app để áp dụng.

**Nội dung config.json:**
```json
{
  "captureIntervalMs": 2000,
  "cameraId": "0",
  "imageWidth": 1920,
  "imageHeight": 1080,
  "imageQuality": 90,
  "focusMode": "continuous",
  "meteringAreaSize": 150,
  "maxImages": 60,
  "focusPoints": [
    { "x": 0.5,  "y": 0.5,  "weight": 1000 },
    { "x": 0.25, "y": 0.25, "weight": 800  },
    { "x": 0.75, "y": 0.25, "weight": 800  },
    { "x": 0.25, "y": 0.75, "weight": 800  },
    { "x": 0.75, "y": 0.75, "weight": 800  }
  ]
}
```

| Trường | Mô tả | Mặc định |
|--------|-------|---------|
| `captureIntervalMs` | Khoảng cách giữa 2 lần chụp (ms) | `2000` |
| `cameraId` | Camera dùng: `"0"` = sau, `"1"` = trước | `"0"` |
| `imageWidth` / `imageHeight` | Độ phân giải ảnh (app tự chọn size gần nhất mà camera hỗ trợ) | `1920x1080` |
| `imageQuality` | Chất lượng JPEG (1–100) | `90` |
| `focusMode` | `"continuous"` = lấy nét liên tục, `"auto"` = trigger AF trước mỗi lần chụp | `"continuous"` |
| `meteringAreaSize` | Kích thước vùng metering (pixel sensor) | `150` |
| `maxImages` | Số ảnh tối đa giữ trên máy, ảnh cũ tự xóa. `0` = không giới hạn | `60` |
| `focusPoints` | Danh sách điểm lấy nét. `x`, `y` từ `0.0` đến `1.0` (0,0 = góc trên-trái) | 5 điểm |

**Ví dụ focusPoints:**
```
(0,0) ─────────────── (1,0)
  │  (0.25,0.25) (0.75,0.25) │
  │       (0.5, 0.5)          │
  │  (0.25,0.75) (0.75,0.75) │
(0,1) ─────────────── (1,1)
```

---

## Phần 2 — Script Python (`Script_Pull_Picture`)

### Yêu cầu
```bash
pip install --upgrade pip   # không cần thư viện ngoài, chỉ dùng stdlib
```

### Chạy script

```bash
cd E:\MMO\Script_Pull_Picture
python pull_pictures.py
```

Script sẽ tự động:
1. Đợi thiết bị ADB kết nối
2. Quét ảnh mới trên máy mỗi 3 giây
3. Pull ảnh mới về `E:\MMO\Script_Pull_Picture\output\`
4. Tự khôi phục nếu mất kết nối ADB

Dừng script: **Ctrl + C**

### Output mẫu
```
==================================================
  CapturePro — ADB Image Watcher
  Output: E:\MMO\Script_Pull_Picture\output
  Poll interval: 3s
==================================================
[14:23:01] Thiết bị ADB đã kết nối.
[14:23:04] [+] capture_20260505_142302_123.jpg  (tổng: 1)
[14:23:07] [+] capture_20260505_142304_456.jpg  (tổng: 2)
```

---

## Quy trình sử dụng đầy đủ

```
1. Kết nối điện thoại vào PC qua USB
2. Mở app CapturePro trên điện thoại → nhấn START
3. Chạy script trên PC:
       cd E:\MMO\Script_Pull_Picture
       python pull_pictures.py
4. Ảnh tự động xuất hiện trong output\ mỗi ~2 giây
5. Khi xong: nhấn STOP trong app, Ctrl+C trong script
```

---

## Quản lý ảnh thủ công qua ADB

```bash
# Xem danh sách ảnh trên máy
adb shell ls -lt /sdcard/Android/data/com.example.capturepro/files/captures/

# Pull toàn bộ về PC
adb pull /sdcard/Android/data/com.example.capturepro/files/captures/ E:\MMO\output\

# Xóa toàn bộ ảnh trên máy
adb shell rm /sdcard/Android/data/com.example.capturepro/files/captures/*.jpg

# Xem log app realtime
adb logcat -s CameraService:D Camera2Controller:D ImageSaver:D
```

---

## Xử lý sự cố

| Vấn đề | Cách xử lý |
|--------|------------|
| App không chụp khi tắt màn hình | Tắt Battery Optimization cho app: Cài đặt → Pin → CapturePro → Không tối ưu |
| Camera bị app khác chiếm | Đóng hết app dùng camera, STOP → START lại |
| Script báo "Chưa tìm thấy thiết bị ADB" | Kiểm tra `adb devices`, cắm lại USB, chấp nhận popup "Allow USB Debugging" trên điện thoại |
| Ảnh bị mờ | Đổi `focusMode` thành `"auto"` trong config.json |
| Muốn đổi số điểm lấy nét | Sửa mảng `focusPoints` trong config.json, push lên máy, restart service |
