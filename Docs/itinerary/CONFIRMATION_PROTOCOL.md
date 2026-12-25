# Đề cương kiểm chứng độc lập

Viết ngày 25/12/2026, trước khi xuất dữ liệu và trước khi chạy bất kỳ thuật toán nào trên các khu vực dưới đây. Lúc viết chỉ mới biết số điểm tham quan có ở mỗi khu vực. Nội dung không sửa sau khi có kết quả; mọi thay đổi so với đề cương phải ghi trong báo cáo.

## Vì sao cần

15 bộ dữ liệu của lần so sánh đầu đến từ 5 thành phố, bộ nhỏ nằm trọn trong bộ lớn, nên chỉ có 5 đơn vị độc lập. Với 5 cặp, kiểm định Wilcoxon chính xác hai phía không thể cho p dưới 0,0625. Ngoài ra Greedy có tính điểm và cấu hình giá trị như nhau được thêm sau khi đã thấy kết quả.

## Dữ liệu

- **Danh sách gốc:** 56 tỉnh lỵ theo 63 tỉnh, thành trước sắp xếp năm 2025, trừ 7 nơi đã dùng (`ai-agent-eval/itinerary/confirmation-areas.csv`).
- **Ứng viên:** điểm tham quan trong bán kính 30 km quanh trung tâm, tối đa 60, sở thích di tích và thiên nhiên. Bỏ mọi điểm đã có trong các bộ cũ.
- **Chọn khu vực:** lặp lại việc lấy khu vực còn nhiều điểm nhất (bằng nhau thì theo thứ tự danh sách), rồi loại các điểm của nó khỏi những khu vực còn lại, đến khi không còn khu vực nào có từ 8 điểm. Vì vậy không điểm tham quan nào xuất hiện hai lần.
- **Số ngày:** phần nguyên của số điểm chia 8, ít nhất 1, nhiều nhất 5, để luôn có khoảng gấp đôi số điểm so với sức chứa 4 điểm/ngày.
- Mọi thứ khác giống lần so sánh đầu: từ thứ Hai 11/01/2027, 08:00–21:00, có bữa trưa và tối.
- Không loại khu vực nào sau khi thấy kết quả.

## Phương pháp

Tham số GA giữ nguyên (quần thể 100, 200 thế hệ, đột biến 0,2). 30 hạt giống (1–30) cho mỗi phương pháp ngẫu nhiên. Ngoài Greedy và Greedy có tính điểm, thêm hai đối chứng **cùng ngân sách**, tức cùng số lần giải mã mà GA đã dùng với cùng hạt giống:

- *Tìm ngẫu nhiên:* thử các thứ tự ngẫu nhiên và giữ nghiệm tốt nhất. Trả lời câu hỏi GA có thật sự học được gì không.
- *Tìm kiếm cục bộ:* bắt đầu từ nghiệm Greedy, mỗi bước dùng đúng ba phép đột biến của GA và nhận nếu không kém hơn. Trả lời câu hỏi có cần quần thể và lai ghép không.

## Giả thuyết

Đơn vị phân tích là khu vực, dùng trung bình 30 hạt giống. Wilcoxon dấu-hạng chính xác, hai phía, hiệu chỉnh Holm cho cả bảy giả thuyết ở mức 5%.

| Mã | Cấu hình | So sánh | Chỉ số |
|---|---|---|---|
| H1 | Dịch vụ | GA khởi tạo ngẫu nhiên so với Greedy | Mục tiêu |
| H2 | Dịch vụ | GA có nghiệm Greedy so với Greedy có tính điểm | Mục tiêu |
| H3 | Giá trị như nhau | GA có nghiệm Greedy so với Greedy | Di chuyển/điểm |
| H4 | Giá trị như nhau | GA có nghiệm Greedy so với Greedy | Số điểm |
| H5 | Dịch vụ | GA khởi tạo ngẫu nhiên so với tìm ngẫu nhiên | Mục tiêu |
| H6 | Dịch vụ | GA có nghiệm Greedy so với tìm kiếm cục bộ | Mục tiêu |
| H7 | Giá trị như nhau | GA có nghiệm Greedy so với tìm kiếm cục bộ | Mục tiêu |

H1 dùng GA khởi tạo ngẫu nhiên vì GA có nghiệm Greedy không thể kém Greedy theo cách xây dựng, nên thắng ở đó không chứng minh được gì.

Mỗi giả thuyết báo cáo kèm chênh lệch trung bình, khoảng tin cậy 95% bootstrap theo khu vực (10.000 lần), số khu vực thắng/thua và tương quan hạng (rank-biserial).

## Phân tích mô tả, không kiểm định

- **Khoảng cách tới nghiệm tốt nhất từng biết:** nghiệm tốt nhất trong mọi lần chạy, cộng ba lần tìm kiếm cục bộ dài 300.000 lần giải mã mỗi khu vực.
- **Độ nhạy:** đổi từng yếu tố một, với 10 hạt giống, trên 11 khu vực mới và bộ 20 điểm/3 ngày của 5 thành phố cũ: nhịp 3 và 6 điểm/ngày; không có sở thích; sở thích bảo tàng và tôn giáo; bắt đầu thứ Bảy; thời lượng tham quan ×0,75 và ×1,25; thời gian di chuyển ×1,5; giờ mở cửa giả định hẹp lại 1 giờ ở mỗi đầu; không xếp bữa ăn; trọng số di chuyển và chờ 0,5 và 2; trọng số độ nổi bật 0 và 10.

## Kiểm tra độc lập

Mọi lịch trình của lần kiểm chứng được lưu trong CSV. Một chương trình Python riêng đọc lại dữ liệu gốc, kiểm tra ràng buộc và tính lại mục tiêu, không dùng chung mã với chương trình Java.
