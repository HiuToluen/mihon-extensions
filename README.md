# Extension Mihon: LuotTruyen + TruyenQQ VN

Kho extension cá nhân cho [Mihon](https://mihon.app), gồm 2 nguồn truyện tiếng Việt:

| Extension | Web | Ghi chú |
|---|---|---|
| **LuotTruyen** | luottruyen22.com | Tự dò domain mới (luottruyen23, 24…) mỗi lần mở app. Đọc chap cần đăng nhập qua WebView một lần. |
| **TruyenQQ VN** | truyenqq.com.vn | Khác extension "TruyenQQ" của keiyoushi (trỏ tới truyenqqko.com). Theo redirect khi web đổi domain. |

Code dựa trên bộ khung build của [keiyoushi/extensions-source](https://github.com/keiyoushi/extensions-source) (Apache 2.0, xem `LICENSE`). Code của 2 nguồn nằm ở `src/vi/luottruyen` và `src/vi/truyenqqvn`.

## Cài đặt lần đầu (làm 1 lần)

1. Tạo repo mới trên GitHub (Public), rồi đưa toàn bộ thư mục này lên nhánh `main`. **Không** đưa thư mục `KHOA-KY-BI-MAT` lên (đã có trong `.gitignore`).
2. Trong repo trên GitHub: **Settings → Secrets and variables → Actions → New repository secret**, tạo 4 secret theo file `KHOA-KY-BI-MAT/GITHUB-SECRETS.txt`.
3. Vào tab **Actions**, chọn workflow **Build extensions**, bấm **Run workflow**. Chờ khoảng 5–10 phút đến khi có dấu ✅.
4. Workflow tạo nhánh `repo` chứa file `index.pb`. Link kho của bạn là:
   `https://raw.githubusercontent.com/<tên-tài-khoản>/<tên-repo>/repo/index.pb`

## Thêm vào Mihon

1. Mihon → **Thêm → Cài đặt → Duyệt → Kho tiện ích → Thêm**, dán link kho ở trên.
2. **Duyệt → Tiện ích**: cài **LuotTruyen** và **TruyenQQ VN**. Mihon sẽ hỏi có tin cậy chữ ký không, chọn **Tin cậy**.
3. **LuotTruyen**: mở một truyện bất kỳ → bấm biểu tượng 🌐 (WebView) → đăng nhập tài khoản LuotTruyen → quay lại. Chỉ cần làm 1 lần.
4. Tìm truyện, bấm ♥ để thêm vào thư viện. Chap đang đọc: nhấn giữ chap đó → **Đánh dấu các chap trước là đã đọc**.

## Khi web đổi domain

- **LuotTruyen**: extension tự thử domain hiện tại và 5 số tiếp theo mỗi lần mở app, nên thường không cần làm gì. Sau khi đổi domain có thể phải đăng nhập lại qua WebView.
- Nếu tự dò không được: **Duyệt → Tiện ích → (extension) → Cài đặt → Custom base URL**, nhập domain mới.

## Sửa code

Sửa file trong `src/vi/...`, tăng `versionCode` trong `build.gradle.kts` của extension đó, rồi đẩy lên `main`. GitHub Actions tự build và Mihon sẽ báo có bản cập nhật.
