# So sánh Genetic Algorithm và Greedy cho bài toán lập lịch trình

> Tệp này được sinh từ `ai-agent-eval/itinerary/report.template.md` và các tệp CSV trong `results/`. Không sửa trực tiếp.

## Kết luận

- GA có nghiệm Greedy đạt giá trị mục tiêu cao hơn Greedy trung bình **10,6%** (thấp nhất 0,0%, cao nhất 25,8%) trên 15 bộ dữ liệu; 1 bộ không cải thiện.
- Phần tăng đến chủ yếu từ việc **chọn điểm nổi bật và hợp sở thích hơn**, không phải từ việc đi ít hơn: so với Greedy, GA di chuyển ít hơn ở 6 bộ nhưng nhiều hơn ở 8 bộ. Không nên phát biểu rằng GA luôn giảm thời gian di chuyển.
- Cả ba phương pháp xếp số điểm tham quan như nhau và mọi lịch trình đều hợp lệ (số lần vi phạm: 0 trên 2260 lần chạy).
- Trên 10 bộ nhỏ có thể liệt kê hết, khoảng cách trung bình tới nghiệm tốt nhất là 0,09% với GA có nghiệm Greedy, 0,09% với GA khởi tạo ngẫu nhiên và 5,33% với Greedy.

![Mức tăng giá trị mục tiêu](gain.svg)

## Cách đo

- **Dữ liệu:** địa điểm và giờ mở cửa từ place-service, ma trận thời gian từ OSRM, xuất ngày 23/12/2026 và đóng băng trong `ai-agent-eval/itinerary/instances` cùng `SHA256SUMS`. Tệp sai checksum làm chương trình dừng. Khi chạy không cần mạng hay cơ sở dữ liệu.
- **Bộ so sánh:** Hà Nội, Đà Nẵng, Huế, Hồ Chí Minh, Đà Lạt; mỗi nơi xin 10 điểm/1 ngày, 20 điểm/3 ngày, 40 điểm/5 ngày trong bán kính 20 km. Nơi không đủ điểm dùng số thật ghi trong bảng (Đà Nẵng 23, Đà Lạt 25).
- **Yêu cầu chung:** từ thứ Hai 11/01/2027, 08:00–21:00, nhịp vừa phải (tối đa 4 điểm/ngày), có bữa trưa và tối, sở thích di tích và thiên nhiên.
- **Công bằng:** các phương pháp dùng chung ứng viên, ma trận, quy tắc bữa ăn và bộ giải mã. Tính hợp lệ do một bộ kiểm tra viết riêng xác nhận.
- **Hàm mục tiêu:** mỗi điểm tham quan được 30 + 5 × độ nổi bật + 20 nếu hợp sở thích ("điểm tham quan quy đổi"), trừ 1 cho mỗi phút di chuyển và mỗi phút chờ.
- **Lặp lại:** GA chạy 30 hạt giống (1–30) mỗi bộ. Greedy là tất định, lặp 30 lần chỉ để đo thời gian. Giới hạn 2 giây của dịch vụ được tắt để kết quả tái lập được; số lần bị cắt vì thời gian: 0. Hai lần chạy toàn bộ cho cùng mọi cột trừ thời gian.
- **Kiểm định:** Wilcoxon dấu-hạng, hai phía, tính chính xác, ghép cặp theo trung bình của từng bộ dữ liệu.
- **Máy đo:** Intel Core i5-1340P, 16 GB RAM, OpenJDK 21, 4 luồng song song, máy đang chạy các chương trình khác. Thời gian chỉ để tham khảo; số đo trong container ghi ở README của ai-agent-service.

## Chọn tham số

Chỉ dùng Ninh Bình và Nha Trang, không trùng bộ so sánh, và chốt trước khi chạy so sánh.

Trọng số thời gian là lựa chọn thiết kế chứ không phải kết quả tối ưu: đổi trọng số là đổi chính thước đo. Mức 1,00 được chọn vì giảm thời gian di chuyển mà không mất điểm tham quan; mức 2,00 gần như không giảm thêm.

| Trọng số phút di chuyển và chờ | Số điểm trung bình | Di chuyển (phút) | Chờ (phút) |
|---|---|---|---|
| 0,25 | 9,67 | 246,5 | 0,0 |
| 0,50 | 9,67 | 232,4 | 0,0 |
| 1,00 | 9,67 | 220,7 | 0,0 |
| 2,00 | 9,67 | 220,2 | 0,0 |

Lưới tham số GA, 10 hạt giống mỗi cấu hình. Cấu hình in đậm được chọn: khoảng cách 0,58% so với 0,49% của cấu hình tốt nhất, trong khi cấu hình tốt nhất chạy lâu gấp 2,4 lần.

| Quần thể | Số thế hệ | Đột biến | Khoảng cách tới nghiệm tốt nhất | Thời gian (ms) |
|---|---|---|---|---|
| 200 | 200 | 0,20 | 0,489% | 250 |
| 200 | 400 | 0,20 | 0,489% | 294 |
| 200 | 400 | 0,05 | 0,553% | 258 |
| 200 | 200 | 0,05 | 0,557% | 232 |
| 200 | 100 | 0,20 | 0,561% | 195 |
| **100** | **200** | **0,20** | **0,580%** | **105** |
| 100 | 400 | 0,20 | 0,580% | 111 |
| 200 | 200 | 0,10 | 0,598% | 232 |
| 200 | 400 | 0,10 | 0,598% | 257 |
| 100 | 100 | 0,20 | 0,623% | 103 |
| 200 | 100 | 0,05 | 0,644% | 198 |
| 50 | 200 | 0,20 | 0,658% | 67 |
| 50 | 400 | 0,20 | 0,658% | 59 |
| 200 | 100 | 0,10 | 0,681% | 195 |
| 50 | 100 | 0,20 | 0,694% | 60 |
| 100 | 200 | 0,10 | 0,754% | 107 |
| 100 | 400 | 0,10 | 0,754% | 99 |
| 100 | 200 | 0,05 | 0,828% | 111 |
| 100 | 400 | 0,05 | 0,828% | 106 |
| 100 | 100 | 0,10 | 0,837% | 101 |
| 100 | 100 | 0,05 | 0,958% | 105 |
| 50 | 200 | 0,10 | 1,010% | 72 |
| 50 | 400 | 0,10 | 1,010% | 68 |
| 50 | 100 | 0,10 | 1,148% | 71 |
| 50 | 100 | 0,05 | 1,588% | 100 |
| 50 | 200 | 0,05 | 1,588% | 55 |
| 50 | 400 | 0,05 | 1,588% | 57 |

## Kết quả so sánh

Trung bình ± độ lệch chuẩn; không ghi độ lệch khi mọi lần chạy bằng nhau. Lần chạy GA lâu nhất mất 740 ms.

| Bộ dữ liệu | Phương pháp | Mục tiêu | Điểm tham quan quy đổi | Số điểm | Di chuyển (phút) | Di chuyển/điểm | Chờ (phút) | Hợp lệ | Thời gian chạy (ms) |
|---|---|---|---|---|---|---|---|---|---|
| Hà Nội, 10 điểm/1 ngày | Greedy | 225,0 | 265,0 | 4 | 40,0 | 10,0 | 0,0 | 100% | 0,9 ± 1,8 |
|  | GA, khởi tạo ngẫu nhiên | 247,0 | 285,0 | 4 | 38,0 | 9,5 | 0,0 | 100% | 54,1 ± 32,2 |
|  | GA, có nghiệm Greedy | 247,0 ± 0,2 | 285,2 ± 0,9 | 4 | 38,2 ± 1,1 | 9,6 ± 0,3 | 0,0 | 100% | 30,5 ± 10,6 |
| Hà Nội, 20 điểm/3 ngày | Greedy | 579,0 | 715,0 | 12 | 136,0 | 11,3 | 0,0 | 100% | 0,1 ± 0,1 |
|  | GA, khởi tạo ngẫu nhiên | 689,0 ± 4,1 | 825,0 | 12 | 136,0 ± 4,1 | 11,3 ± 0,3 | 0,0 | 100% | 143,8 ± 86,9 |
|  | GA, có nghiệm Greedy | 689,9 ± 3,1 | 825,0 | 12 | 135,1 ± 3,1 | 11,3 ± 0,3 | 0,0 | 100% | 159,8 ± 80,7 |
| Hà Nội, 40 điểm/5 ngày | Greedy | 856,0 | 1150,0 | 20 | 238,0 | 11,9 | 56,0 | 100% | 0,1 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 1077,5 ± 8,0 | 1317,8 ± 2,8 | 20 | 240,3 ± 7,4 | 12,0 ± 0,4 | 0,0 | 100% | 488,0 ± 117,7 |
|  | GA, có nghiệm Greedy | 1076,9 ± 7,0 | 1317,2 ± 4,3 | 20 | 240,2 ± 6,3 | 12,0 ± 0,3 | 0,0 | 100% | 310,6 ± 77,8 |
| Đà Nẵng, 10 điểm/1 ngày | Greedy | 185,0 | 230,0 | 4 | 45,0 | 11,2 | 0,0 | 100% | 0,3 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 184,8 ± 0,8 | 229,8 ± 0,9 | 4 | 45,0 ± 0,4 | 11,3 ± 0,1 | 0,0 | 100% | 24,4 ± 7,6 |
|  | GA, có nghiệm Greedy | 185,0 | 230,0 | 4 | 45,0 | 11,2 | 0,0 | 100% | 21,9 ± 6,0 |
| Đà Nẵng, 20 điểm/3 ngày | Greedy | 457,0 | 595,0 | 12 | 138,0 | 11,5 | 0,0 | 100% | 0,0 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 462,4 ± 2,5 | 604,0 ± 11,8 | 12 | 141,6 ± 12,4 | 11,8 ± 1,0 | 0,0 | 100% | 155,0 ± 57,9 |
|  | GA, có nghiệm Greedy | 461,8 ± 1,0 | 595,0 | 12 | 133,2 ± 1,0 | 11,1 ± 0,1 | 0,0 | 100% | 103,2 ± 36,9 |
| Đà Nẵng, 23 điểm/5 ngày | Greedy | 616,0 | 980,0 | 20 | 364,0 | 18,2 | 0,0 | 100% | 0,0 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 646,3 ± 9,5 | 1008,8 ± 9,1 | 20 | 362,5 ± 14,4 | 18,1 ± 0,7 | 0,0 | 100% | 400,2 ± 142,4 |
|  | GA, có nghiệm Greedy | 645,4 ± 5,3 | 1009,0 ± 5,5 | 20 | 363,6 ± 7,3 | 18,2 ± 0,4 | 0,0 | 100% | 264,2 ± 103,9 |
| Huế, 10 điểm/1 ngày | Greedy | 233,0 | 270,0 | 4 | 37,0 | 9,2 | 0,0 | 100% | 0,0 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 248,0 | 275,0 | 4 | 27,0 | 6,8 | 0,0 | 100% | 34,7 ± 8,3 |
|  | GA, có nghiệm Greedy | 248,0 | 275,0 | 4 | 27,0 | 6,8 | 0,0 | 100% | 45,2 ± 8,9 |
| Huế, 20 điểm/3 ngày | Greedy | 650,0 | 775,0 | 12 | 125,0 | 10,4 | 0,0 | 100% | 0,0 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 676,4 ± 1,4 | 809,2 ± 6,2 | 12 | 132,8 ± 6,5 | 11,1 ± 0,5 | 0,0 | 100% | 292,4 ± 93,3 |
|  | GA, có nghiệm Greedy | 675,4 ± 3,2 | 804,5 ± 7,5 | 12 | 129,1 ± 6,7 | 10,8 ± 0,6 | 0,0 | 100% | 200,9 ± 74,2 |
| Huế, 40 điểm/5 ngày | Greedy | 894,0 | 1075,0 | 20 | 181,0 | 9,1 | 0,0 | 100% | 0,1 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 1031,0 ± 6,8 | 1268,7 ± 9,8 | 20 | 237,7 ± 10,2 | 11,9 ± 0,5 | 0,0 | 100% | 424,8 ± 123,7 |
|  | GA, có nghiệm Greedy | 1030,7 ± 5,7 | 1270,0 ± 9,6 | 20 | 239,3 ± 9,2 | 12,0 ± 0,5 | 0,0 | 100% | 309,6 ± 80,6 |
| Hồ Chí Minh, 10 điểm/1 ngày | Greedy | 186,0 | 220,0 | 4 | 34,0 | 8,5 | 0,0 | 100% | 0,0 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 214,0 | 260,0 | 4 | 46,0 | 11,5 | 0,0 | 100% | 18,1 ± 1,4 |
|  | GA, có nghiệm Greedy | 214,0 | 260,0 | 4 | 46,0 | 11,5 | 0,0 | 100% | 20,6 ± 5,5 |
| Hồ Chí Minh, 20 điểm/3 ngày | Greedy | 542,0 | 660,0 | 12 | 118,0 | 9,8 | 0,0 | 100% | 0,0 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 587,0 ± 4,0 | 728,0 ± 3,9 | 12 | 141,0 ± 3,8 | 11,7 ± 0,3 | 0,0 | 100% | 141,0 ± 54,2 |
|  | GA, có nghiệm Greedy | 586,3 ± 3,3 | 727,7 ± 4,3 | 12 | 141,4 ± 4,6 | 11,8 ± 0,4 | 0,0 | 100% | 162,0 ± 67,7 |
| Hồ Chí Minh, 40 điểm/5 ngày | Greedy | 851,0 | 1070,0 | 20 | 219,0 | 10,9 | 0,0 | 100% | 0,0 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 917,7 ± 5,8 | 1147,7 ± 4,1 | 20 | 230,0 ± 6,9 | 11,5 ± 0,3 | 0,0 | 100% | 312,2 ± 52,5 |
|  | GA, có nghiệm Greedy | 919,3 ± 5,9 | 1148,0 ± 4,8 | 20 | 228,7 ± 5,9 | 11,4 ± 0,3 | 0,0 | 100% | 318,9 ± 95,6 |
| Đà Lạt, 10 điểm/1 ngày | Greedy | 154,0 | 200,0 | 4 | 46,0 | 11,5 | 0,0 | 100% | 0,0 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 178,0 | 245,0 | 4 | 67,0 | 16,8 | 0,0 | 100% | 29,2 ± 6,3 |
|  | GA, có nghiệm Greedy | 178,0 | 245,0 | 4 | 67,0 | 16,8 | 0,0 | 100% | 25,5 ± 7,5 |
| Đà Lạt, 20 điểm/3 ngày | Greedy | 413,0 | 585,0 | 12 | 150,0 | 12,5 | 22,0 | 100% | 0,0 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 471,6 ± 2,8 | 625,0 | 12 | 153,4 ± 2,8 | 12,8 ± 0,2 | 0,0 | 100% | 154,4 ± 49,4 |
|  | GA, có nghiệm Greedy | 471,9 ± 2,4 | 625,0 | 12 | 153,1 ± 2,4 | 12,8 ± 0,2 | 0,0 | 100% | 124,7 ± 38,8 |
| Đà Lạt, 25 điểm/5 ngày | Greedy | 622,0 | 955,0 | 20 | 311,0 | 15,6 | 22,0 | 100% | 0,0 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 690,2 ± 5,7 | 978,3 ± 2,4 | 20 | 288,1 ± 5,7 | 14,4 ± 0,3 | 0,0 | 100% | 301,1 ± 90,1 |
|  | GA, có nghiệm Greedy | 691,7 ± 4,9 | 976,5 ± 2,3 | 20 | 284,8 ± 5,1 | 14,2 ± 0,3 | 0,0 | 100% | 235,8 ± 65,4 |

![Phút di chuyển trên mỗi điểm](travel.svg)

Greedy phải chờ ở: Hà Nội, 40 điểm/5 ngày, Đà Lạt, 20 điểm/3 ngày, Đà Lạt, 25 điểm/5 ngày. GA không có thời gian chờ ở bộ nào.

### Kiểm định

| So sánh | Chỉ số | Chênh lệch trung bình | Cao hơn | Thấp hơn | Bằng | p | Khác biệt ở mức 5% |
|---|---|---|---|---|---|---|---|
| GA, khởi tạo ngẫu nhiên so với Greedy | Mục tiêu | 57,19 | 14 | 1 | 0 | <0,001 | có |
| GA, khởi tạo ngẫu nhiên so với Greedy | Điểm tham quan quy đổi | 57,49 | 14 | 1 | 0 | <0,001 | có |
| GA, khởi tạo ngẫu nhiên so với Greedy | Số điểm | 0,00 | 0 | 0 | 15 | 1,000 | không |
| GA, khởi tạo ngẫu nhiên so với Greedy | Di chuyển | 6,96 | 11 | 4 | 0 | 0,081 | không |
| GA, khởi tạo ngẫu nhiên so với Greedy | Di chuyển/điểm | 0,71 | 11 | 4 | 0 | 0,121 | không |
| GA, khởi tạo ngẫu nhiên so với Greedy | Chờ | -6,67 | 0 | 3 | 12 | 0,250 | không |
| GA, có nghiệm Greedy so với Greedy | Mục tiêu | 57,22 | 14 | 0 | 1 | <0,001 | có |
| GA, có nghiệm Greedy so với Greedy | Điểm tham quan quy đổi | 56,53 | 13 | 0 | 2 | <0,001 | có |
| GA, có nghiệm Greedy so với Greedy | Số điểm | 0,00 | 0 | 0 | 15 | 1,000 | không |
| GA, có nghiệm Greedy so với Greedy | Di chuyển | 5,98 | 8 | 6 | 1 | 0,296 | không |
| GA, có nghiệm Greedy so với Greedy | Di chuyển/điểm | 0,64 | 8 | 6 | 1 | 0,326 | không |
| GA, có nghiệm Greedy so với Greedy | Chờ | -6,67 | 0 | 3 | 12 | 0,250 | không |
| GA có nghiệm Greedy so với GA ngẫu nhiên | Mục tiêu | 0,03 | 5 | 7 | 3 | 0,952 | không |

### So với nghiệm tốt nhất

Nghiệm tốt nhất tìm bằng cách thử mọi thứ tự của tối đa 8 điểm qua cùng bộ giải mã, nên là tối ưu trong không gian mà cả hai phương pháp tìm kiếm, không phải trên mọi lịch trình có thể nghĩ ra. "Số lần đạt" là tỉ lệ lần chạy bằng nghiệm này.

| Bộ dữ liệu | Tối ưu | Greedy: khoảng cách | Greedy: số lần đạt | GA, khởi tạo ngẫu nhiên: khoảng cách | GA, khởi tạo ngẫu nhiên: số lần đạt | GA, có nghiệm Greedy: khoảng cách | GA, có nghiệm Greedy: số lần đạt |
|---|---|---|---|---|---|---|---|
| Hà Nội, 8 điểm/1 ngày | 246 | 0,41% | 0% | 0,00% | 100% | 0,00% | 100% |
| Hà Nội, 8 điểm/2 ngày | 450 | 2,22% | 0% | 0,33% | 27% | 0,36% | 20% |
| Đà Nẵng, 8 điểm/1 ngày | 185 | 0,00% | 100% | 0,04% | 97% | 0,00% | 100% |
| Đà Nẵng, 8 điểm/2 ngày | 251 | 3,59% | 0% | 0,32% | 20% | 0,36% | 10% |
| Huế, 8 điểm/1 ngày | 248 | 4,44% | 0% | 0,00% | 100% | 0,00% | 100% |
| Huế, 8 điểm/2 ngày | 464 | 3,88% | 0% | 0,00% | 100% | 0,00% | 100% |
| Hồ Chí Minh, 8 điểm/1 ngày | 214 | 13,08% | 0% | 0,00% | 100% | 0,00% | 100% |
| Hồ Chí Minh, 8 điểm/2 ngày | 398 | 1,01% | 0% | 0,03% | 90% | 0,08% | 80% |
| Đà Lạt, 8 điểm/1 ngày | 178 | 13,48% | 0% | 0,00% | 100% | 0,00% | 100% |
| Đà Lạt, 8 điểm/2 ngày | 304 | 11,18% | 0% | 0,18% | 57% | 0,15% | 57% |

## Hạn chế

- Greedy là baseline gần nhất trước: nó chỉ nhìn khoảng cách, không nhìn độ nổi bật hay sở thích. Một phần lợi thế của GA đến từ đó; một Greedy có tính điểm sẽ là đối thủ mạnh hơn.
- Phần lớn giờ mở cửa và toàn bộ thời lượng tham quan là giả định theo loại địa điểm. Dữ liệu được đóng băng trước khi 9 nơi được rà soát lại theo trang chính thức, nên kết quả không phản ánh lần rà soát đó.
- Thời gian di chuyển giả định đi ô tô, không theo giờ cao điểm. Một cặp điểm ở bộ Hà Nội 40 điểm không có tuyến đường và dùng ước tính.
- 15 bộ dữ liệu từ 5 thành phố, trong đó các bộ cùng thành phố có điểm trùng nhau nên không hoàn toàn độc lập; giá trị p cần đọc thận trọng.
- Chỉ thử một nhịp độ, một cặp sở thích và một ngày bắt đầu.

## Chạy lại

```bash
mvn -o -B -pl ai-agent-eval -am package dependency:build-classpath -DskipTests -Dmdep.outputFile=target/eval-classpath.txt -DincludeScope=runtime
CP=ai-agent-eval/target/classes:$(cat ai-agent-eval/target/eval-classpath.txt)
java -cp "$CP" com.example.aiagent.itinerary.ItineraryExperiment compare ai-agent-eval/itinerary/instances <tệp CSV mới> 4
python3 ai-agent-eval/itinerary/report.py
```

`tune` và `weights` thay cho `compare` tạo lại hai bảng chọn tham số. `report.py --check` báo lỗi nếu báo cáo không khớp CSV.
