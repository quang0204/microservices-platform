# Hướng Dẫn Cú Pháp Template DOCX (`poi-tl 1.12.2` + `Apache POI 5.2.5`)

Tài liệu dành cho người thiết kế mẫu hợp đồng `.docx` (BA / Pháp chế / Vận hành) sử dụng trong `business-service`.

## 1. Biến văn bản & Đối tượng lồng nhau (Placeholder & Nested Object)
- Biến phẳng: `{{document_no}}`, `{{signed_date}}`, `{{loan_amount_formatted}}`
- Biến lồng nhau (dot-path trên Map/Object, **không hỗ trợ SpEL/Java expression** để đảm bảo an toàn):
  - `{{customer.full_name}}`
  - `{{customer.address.city}}`
- Xử lý giá trị `null` / không có dữ liệu: engine dùng `ClearHandler`, tự động xóa sạch placeholder trống (không để lọt chữ `{{...}}` ra file hợp đồng).
- Hỗ trợ tiếng Việt Unicode đầy đủ, placeholder nằm trong **Header**, **Footer**, **Word Table**, và placeholder bị Word tự tách thành nhiều text runs.

## 2. Khối điều kiện (Conditional Section)
Hiển thị đoạn văn bản hoặc nhóm đoạn văn khi biến boolean là `true`, tự ẩn hoàn toàn khi là `false` hoặc `null`:

```text
{{?has_collateral}}
Điều 5. Tài sản bảo đảm: Bên vay cam kết thế chấp tài sản theo Phụ lục đính kèm.
{{/has_collateral}}
```

> Lưu ý: Để làm nhánh `IF / ELSE`, dùng 2 cờ boolean bù nhau do Rule Engine cung cấp (ví dụ `{{?is_individual}}...{{/is_individual}}` và `{{?is_corporate}}...{{/is_corporate}}`).

## 3. Lặp đoạn văn / Phụ lục động (Repeating Paragraphs)
Khi biến là một `List<Map<String, Object>>`, `poi-tl` tự lặp nội dung giữa thẻ mở và thẻ đóng cho từng phần tử (ẩn hoàn toàn nếu list rỗng):

```text
{{?appendices}}
Phụ lục {{code}}: {{title}}
Nội dung: {{summary}}
{{/appendices}}
```

## 4. Bảng lặp dòng động (Repeating Table Rows — `LoopRowTableRenderPolicy`)
Thiết kế bảng Word gồm 2 dòng mẫu:
- **Dòng 1 (Header + Anchor):** tiêu đề cột (`STT` | `Tên quyền lợi` | `Hạn mức{{benefits}}`). `poi-tl 1.12.2` sẽ tự xóa chữ `{{benefits}}` khỏi ô header và lặp **dòng ngay bên dưới** nó.
- **Dòng 2 (Template row):** dùng cú pháp `[tên_cột]` cho từng ô: `[stt]` | `[name]` | `[limit]`.

Khi danh sách `benefits` có N phần tử, bảng tự sinh đúng `N + 1` dòng (1 header + N dòng dữ liệu) giữ nguyên font/border/căn lề của Dòng 2. Khi danh sách rỗng, Dòng 2 được xóa sạch, chỉ còn đúng 1 dòng Header.

## 5. Chèn hình ảnh (Logo, Chữ ký số / Con dấu)
Dùng tiền tố `@` cho placeholder ảnh:
- `{{@logo}}`
- `{{@signature}}`

Kích thước ảnh (pixel) được quy định từ `DocumentModel.ImageAsset` (hỗ trợ `PNG`, `JPEG`).

## 6. Quy tắc bảo mật mẫu tải lên
- Chỉ chấp nhận file `.docx` chuẩn (kiểm tra magic bytes ZIP + cấu trúc OOXML).
- Cấm tuyệt đối macro (`.docm`, `vbaProject.bin`), ZIP bomb và path traversal.
- Template sau khi `PUBLISHED` là **bất biến**; muốn sửa mẫu phải upload phiên bản mới (`DRAFT` -> `PUBLISHED`).
