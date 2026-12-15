# Tải ảnh lên Cloudinary

## Mục tiêu
ADMIN tải ảnh phòng, dịch vụ và gợi ý từ máy thay vì chỉ dán đường dẫn. Ảnh lưu ở Cloudinary; database chỉ giữ đường dẫn như cũ.

## Luồng
1. Web gọi `POST /api/v1/admin/images/upload-ticket` `{purpose}`; backend kiểm tra ADMIN và ký quyền tải **một** ảnh.
2. Trình duyệt gửi ảnh thẳng tới Cloudinary kèm các trường đã ký, nhận `secure_url`.
3. ADMIN bấm lưu; đường dẫn đi qua API ảnh phòng / dịch vụ / gợi ý hiện có.

## Luồng lỗi
- Thiếu cấu hình → 503 `IMAGE_UPLOAD_UNAVAILABLE`; dán đường dẫn `https://` vẫn dùng được.
- Sai loại file hoặc quá 10 MB → web báo trước khi gửi. Cloudinary từ chối → web hiện lý do.

## Bảo mật
- `CLOUDINARY_API_SECRET` chỉ ở backend, không log, không trả về.
- Chữ ký SHA-256 cố định thư mục, tên ngẫu nhiên, định dạng `jpg,png,webp` và mức thu nhỏ (tối đa 1600 px). Không thể ghi đè ảnh cũ.

## Schema
Không có migration.

## File
- Thêm: `service/CloudinarySettings.java`, `service/ImageUploadService.java`, `ImageUploadApiTests.java`.
- Sửa: `controller/AdminExtrasController.java`, `application.properties`, `.env.example`, `OperationsApiTests.java`, `docs/API-CONTRACT.md` §19, `README.md`.

## Cấu hình
Cloudinary Console → Settings → API Keys:
```
CLOUDINARY_CLOUD_NAME=
CLOUDINARY_API_KEY=
CLOUDINARY_API_SECRET=
CLOUDINARY_FOLDER=stayly
```

## Kiểm tra
- `mvnw --batch-mode verify`: 64/64 test đạt.
- Trình duyệt với khóa giả: yêu cầu tới được Cloudinary và bị từ chối vì sai khóa.
- Trình duyệt với tài khoản thật: ảnh phòng 2400×1800 tải lên được, lưu thành 1600×1200 trong `stayly/rooms` và hiện ở trang khách sạn; ảnh gợi ý tải vào `stayly/suggestions` và lưu được.

## Giới hạn
- Bỏ ảnh khỏi phòng, hoặc tải lên rồi không lưu, không xóa ảnh trên Cloudinary.
- Giới hạn 10 MB do web kiểm tra; Cloudinary áp giới hạn riêng của gói.
- Đường dẫn ảnh cũ giữ nguyên, không chuyển sang Cloudinary.

## Thứ tự triển khai
Backend trước, frontend sau.
