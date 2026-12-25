# So sánh Genetic Algorithm và Greedy cho bài toán lập lịch trình

> Tệp này được sinh từ `ai-agent-eval/itinerary/report.template.md` và các tệp CSV trong `results/`. Không sửa trực tiếp.

## Kết luận

Báo cáo gồm ba phần có sức nặng khác nhau. **Phần thăm dò** (15 bộ, 5 thành phố) dùng để phát hiện và đặt giả thuyết. **Phần kiểm chứng** (11 khu vực chưa từng dùng, không chung điểm tham quan nào) kiểm định bảy giả thuyết chốt trước trong [đề cương](CONFIRMATION_PROTOCOL.md). **Phần GA lai** thử một hướng cải tiến sau khi đã thấy kết quả kiểm chứng, nên cũng là thăm dò. Chỉ nên khẳng định những gì phần kiểm chứng ủng hộ.

**Được ủng hộ** (p sau hiệu chỉnh Holm):

- GA tốt hơn Greedy của đề cương về giá trị mục tiêu: trung bình 24,4%, p = 0,012. Kết quả này dùng GA khởi tạo ngẫu nhiên, nên không phải do GA được cho sẵn nghiệm Greedy.
- GA tốt hơn Greedy có tính điểm: trung bình 9,1%, p = 0,007. Lợi thế của GA không chỉ do đối chứng ban đầu yếu.
- Khi mọi điểm có giá trị như nhau, GA giảm thời gian di chuyển trên mỗi điểm so với Greedy: trung bình 7,0%, p = 0,039.
- GA tốt hơn tìm ngẫu nhiên với cùng số lần thử, p = 0,039: tiến hóa có tác dụng thật.

**Không được ủng hộ:**

- GA **không** giúp đi được nhiều điểm hơn Greedy (p = 0,891).
- GA **không** tốt hơn tìm kiếm cục bộ đơn giản với cùng số lần thử (p = 0,891 và p = 0,891). Xu hướng còn nghiêng về tìm kiếm cục bộ, rõ nhất ở khu vực lớn: tại Bắc Ninh, 35 điểm/4 ngày, GA kém nghiệm tốt nhất từng biết 8,1%, tìm kiếm cục bộ kém 3,3%.

**Hướng cải tiến đã thử (thăm dò):** thêm tìm kiếm cục bộ vào GA cho kết quả tốt hơn GA hiện tại (p = 0,005 trở xuống ở cả hai cấu hình, sau hiệu chỉnh) với thời gian chạy tương đương, nhưng chưa cho thấy tốt hơn tìm kiếm cục bộ. Xem [Phần 3](#phần-3-thử-thêm-tìm-kiếm-cục-bộ-vào-ga).

**Không nên viết:** "GA cho lịch trình tối ưu", "GA tăng số điểm tham quan", "GA là thuật toán tốt nhất cho bài toán này", hoặc "GA giảm thời gian di chuyển" mà không nêu cấu hình.

Mọi lịch trình đều hợp lệ. Riêng 2750 lịch trình của phần kiểm chứng được một chương trình thứ hai, viết bằng Python và không chung mã, kiểm tra và tính lại điểm từ dữ liệu gốc.

![Kém nghiệm tốt nhất từng biết bao nhiêu](confirmation.svg)

## Chất lượng dữ liệu

| Nhóm | Khu vực | Số điểm | Điểm có giờ ghi nhận | Quán ăn có giờ ghi nhận | Điểm hợp sở thích | Di chuyển giữa hai điểm, trung vị (phút) | Lâu nhất (phút) | Cặp ước tính |
|---|---|---|---|---|---|---|---|---|
| Bộ đầu | Hà Nội | 40 | 9/40 | 14/25 | 48% | 9 | 32 | 1 |
|  | Đà Nẵng | 23 | 3/23 | 21/25 | 17% | 20 | 85 | 0 |
|  | Huế | 40 | 5/40 | 21/25 | 45% | 12 | 41 | 0 |
|  | Hồ Chí Minh | 40 | 7/40 | 18/25 | 18% | 9 | 23 | 0 |
|  | Đà Lạt | 25 | 2/25 | 19/25 | 16% | 15 | 53 | 0 |
| Kiểm chứng | Bắc Ninh | 35 | 4/35 | 14/25 | 9% | 32 | 86 | 0 |
|  | Thủ Dầu Một | 20 | 2/20 | 20/25 | 20% | 38 | 74 | 0 |
|  | Vũng Tàu | 15 | 0/15 | 11/25 | 7% | 17 | 54 | 0 |
|  | Quy Nhơn | 14 | 2/14 | 21/25 | 14% | 34 | 77 | 0 |
|  | Nam Định | 13 | 0/13 | 12/25 | 0% | 52 | 97 | 0 |
|  | Hạ Long | 12 | 0/12 | 14/25 | 58% | 46 | 152 | 0 |
|  | Cần Thơ | 10 | 3/10 | 19/25 | 10% | 52 | 65 | 0 |
|  | Lào Cai | 8 | 1/8 | 10/25 | 50% | 44 | 136 | 0 |
|  | Việt Trì | 8 | 0/8 | 8/24 | 62% | 34 | 131 | 0 |
|  | Phan Thiết | 8 | 1/8 | 14/25 | 25% | 37 | 58 | 0 |
|  | Biên Hòa | 8 | 1/8 | 19/25 | 0% | 29 | 38 | 0 |

- **Nguồn:** địa điểm, giờ mở cửa và độ nổi bật từ place-service; thời gian di chuyển từ OSRM trên bản đồ OpenStreetMap Việt Nam. Mọi bộ được đóng băng kèm SHA-256.
- **Giờ mở cửa phần lớn là giả định:** chỉ 26/168 điểm ở bộ đầu và 14/151 điểm ở bộ kiểm chứng có giờ ghi nhận; còn lại dùng giờ mặc định theo loại. Toàn bộ thời lượng tham quan cũng là giá trị mặc định theo loại.
- **Ảnh hưởng tới kết luận:** mọi phương pháp dùng chung dữ liệu nên phép so sánh vẫn công bằng, nhưng lịch trình cụ thể có thể sai so với thực tế. Phần độ nhạy đổi thời lượng ±25%, thu hẹp giờ giả định và tăng thời gian di chuyển để xem kết luận có đổi không.
- **Hai nhóm khác nhau:** khu vực kiểm chứng ít điểm hơn và các điểm cách xa nhau hơn, vì bán kính là 30 km thay vì 20 km. Đây là phép thử ở điều kiện khác, không phải lặp lại y hệt.

# Phần 1: Kiểm chứng độc lập

Đề cương (SHA-256 bắt đầu bằng `9423f837a0e0`) được viết trước khi xuất dữ liệu. Nếu tệp bị sửa, chương trình sinh báo cáo sẽ dừng. Không có thay đổi nào so với đề cương và không khu vực nào bị loại.

## Bảy giả thuyết

| Mã | Cấu hình | So sánh | Chỉ số | Chênh lệch trung bình | KTC 95% | Cao hơn | Thấp hơn | Bằng | Tương quan hạng | p | p Holm | Khác biệt ở mức 5% |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| H1 | Dịch vụ | GA, khởi tạo ngẫu nhiên so với Greedy | Mục tiêu | 29,52 | 17,52 đến 41,95 | 10 | 0 | 1 | 1,00 | 0,002 | 0,012 | có |
| H2 | Dịch vụ | GA, có nghiệm Greedy so với Greedy có tính điểm | Mục tiêu | 14,68 | 6,29 đến 27,29 | 11 | 0 | 0 | 1,00 | <0,001 | 0,007 | có |
| H3 | Giá trị như nhau | GA, có nghiệm Greedy so với Greedy | Di chuyển/điểm | -2,00 | -3,56 đến -0,69 | 1 | 9 | 1 | -0,89 | 0,010 | 0,039 | có |
| H4 | Giá trị như nhau | GA, có nghiệm Greedy so với Greedy | Số điểm | 0,00 | -0,37 đến 0,33 | 3 | 2 | 6 | -0,20 | 0,812 | 0,891 | **không** |
| H5 | Dịch vụ | GA, khởi tạo ngẫu nhiên so với Tìm ngẫu nhiên | Mục tiêu | 11,70 | 0,36 đến 30,72 | 8 | 0 | 3 | 1,00 | 0,008 | 0,039 | có |
| H6 | Dịch vụ | GA, có nghiệm Greedy so với Tìm kiếm cục bộ | Mục tiêu | -2,07 | -5,72 đến 0,15 | 1 | 3 | 7 | -0,60 | 0,375 | 0,891 | **không** |
| H7 | Giá trị như nhau | GA, có nghiệm Greedy so với Tìm kiếm cục bộ | Mục tiêu | -4,64 | -13,40 đến 0,51 | 2 | 5 | 4 | -0,50 | 0,297 | 0,891 | **không** |

Đơn vị phân tích là khu vực (n = 11). Khoảng tin cậy là bootstrap theo khu vực, chưa hiệu chỉnh nhiều lần kiểm định. Tương quan hạng bằng 1 hoặc −1 nghĩa là mọi khu vực có khác biệt đều nghiêng về một phía. "Không khác biệt" không có nghĩa là đã chứng minh hai phương pháp ngang nhau.

## GA so với tìm kiếm cục bộ

| Cấu hình | Khu vực | Tốt nhất từng biết | Greedy: kém | Greedy có tính điểm: kém | Tìm ngẫu nhiên: kém | Tìm kiếm cục bộ: kém | GA, khởi tạo ngẫu nhiên: kém | GA, có nghiệm Greedy: kém |
|---|---|---|---|---|---|---|---|---|
| Dịch vụ | Bắc Ninh, 35 điểm/4 ngày | 358 | 110,0 | 99,0 | 137,4 | 11,8 | 48,6 | 29,0 |
|  | Thủ Dầu Một, 20 điểm/2 ngày | 242 | 57,0 | 32,0 | 40,4 | 4,5 | 5,1 | 10,7 |
|  | Vũng Tàu, 15 điểm/1 ngày | 146 | 13,0 | 9,0 | 2,4 | 1,4 | 0,4 | 0,4 |
|  | Quy Nhơn, 14 điểm/1 ngày | 157 | 22,0 | 2,0 | 0,4 | 0,0 | 0,0 | 0,0 |
|  | Nam Định, 13 điểm/1 ngày | 85 | 4,0 | 4,0 | 0,8 | 0,0 | 0,0 | 0,0 |
|  | Hạ Long, 12 điểm/1 ngày | 205 | 23,0 | 13,0 | 1,4 | 0,0 | 0,1 | 0,4 |
|  | Cần Thơ, 10 điểm/1 ngày | 127 | 0,0 | 1,0 | 0,0 | 0,0 | 0,0 | 0,0 |
|  | Lào Cai, 8 điểm/1 ngày | 121 | 50,0 | 15,0 | 0,0 | 0,0 | 0,0 | 0,0 |
|  | Việt Trì, 8 điểm/1 ngày | 138 | 33,0 | 13,0 | 0,1 | 0,0 | 0,0 | 0,0 |
|  | Phan Thiết, 8 điểm/1 ngày | 157 | 54,0 | 1,0 | 0,0 | 0,0 | 0,0 | 0,0 |
|  | Biên Hòa, 8 điểm/1 ngày | 85 | 13,0 | 13,0 | 0,1 | 0,0 | 0,0 | 0,0 |
| Giá trị như nhau | Bắc Ninh, 35 điểm/4 ngày | 340 | 212,0 | 218,0 | 302,0 | 58,0 | 139,9 | 103,9 |
|  | Thủ Dầu Một, 20 điểm/2 ngày | 159 | 37,0 | 37,0 | 93,0 | 14,8 | 24,8 | 19,4 |
|  | Vũng Tàu, 15 điểm/1 ngày | 172 | 21,0 | 21,0 | 20,3 | 11,3 | 16,0 | 12,7 |
|  | Quy Nhơn, 14 điểm/1 ngày | 113 | 0,0 | 0,0 | 13,5 | 0,0 | 5,0 | 0,0 |
|  | Nam Định, 13 điểm/1 ngày | 30 | 37,0 | 37,0 | 15,6 | 3,5 | 5,7 | 7,3 |
|  | Hạ Long, 12 điểm/1 ngày | 99 | 1,0 | 1,0 | 2,1 | 0,0 | 0,5 | 0,0 |
|  | Cần Thơ, 10 điểm/1 ngày | 38 | 16,0 | 16,0 | 2,3 | 1,3 | 0,3 | 0,5 |
|  | Lào Cai, 8 điểm/1 ngày | 64 | 2,0 | 2,0 | 0,0 | 0,0 | 0,0 | 0,0 |
|  | Việt Trì, 8 điểm/1 ngày | 33 | 18,0 | 11,0 | 0,9 | 0,8 | 0,6 | 1,0 |
|  | Phan Thiết, 8 điểm/1 ngày | 67 | 100,0 | 43,0 | 1,0 | 4,9 | 0,7 | 0,7 |
|  | Biên Hòa, 8 điểm/1 ngày | 87 | 8,0 | 0,0 | 3,0 | 0,0 | 0,0 | 0,0 |

- Ở cấu hình của dịch vụ, GA hơn ở 1 khu vực, kém ở 3 và bằng ở 7. Phần lớn khu vực nhỏ đến mức cả hai cùng tới nghiệm tốt nhất, nên khác biệt chỉ lộ ra ở khu vực lớn, và ở hai khu vực lớn nhất tìm kiếm cục bộ tốt hơn trong cả hai cấu hình.
- Ở cấu hình giá trị như nhau, tại Bắc Ninh, 35 điểm/4 ngày, GA kém nghiệm tốt nhất từng biết 30,6%, tìm kiếm cục bộ kém 17,0%.
- "Tốt nhất từng biết" lấy từ mọi lần chạy, kể cả ba lần tìm kiếm cục bộ dài 300.000 lần thử. Nghiệm tối ưu thật có thể còn tốt hơn.
- **Cập nhật sau kiểm chứng:** các lần chạy ở Phần 3 tìm được nghiệm tốt hơn cho 2 trường hợp của cấu hình giá trị như nhau, nên cột "Tốt nhất từng biết" và các khoảng cách ở cấu hình đó đã tính theo nghiệm mới. Bảy kiểm định không dùng cột này nên không đổi.

## Độ nhạy

Mỗi dòng đổi đúng một yếu tố, chạy trên 16 khu vực độc lập (11 khu vực mới và 5 thành phố cũ, bộ 20 điểm/3 ngày), 10 hạt giống. Mỗi ô ghi chênh lệch mục tiêu trung bình và (số khu vực GA hơn/kém). Tổng cộng 10080 lần chạy, không lần nào vi phạm ràng buộc. Phần này là mô tả, không kiểm định.

| Thay đổi | GA so với Greedy | GA so với Greedy có tính điểm | GA ngẫu nhiên so với tìm ngẫu nhiên | GA so với tìm kiếm cục bộ | Di chuyển, GA so với Greedy |
|---|---|---|---|---|---|
| Không đổi | 36,4 (15/0) | 19,4 (16/0) | 16,5 (12/0) | -2,2 (2/6) | -2,1% |
| Nhịp 3 điểm/ngày | 34,8 (16/0) | 12,9 (12/1) | 11,8 (8/0) | -0,9 (3/5) | 6,3% |
| Nhịp 6 điểm/ngày | 35,6 (15/0) | 41,1 (15/0) | 24,7 (14/1) | -2,7 (2/10) | -3,5% |
| Không có sở thích | 22,0 (15/0) | 12,9 (16/0) | 16,1 (12/0) | -2,4 (0/7) | -5,9% |
| Sở thích bảo tàng và tôn giáo | 30,1 (14/0) | 16,9 (15/0) | 18,9 (11/1) | -2,2 (3/8) | 2,0% |
| Bắt đầu thứ Bảy | 35,9 (15/0) | 19,9 (16/0) | 16,5 (12/0) | -1,8 (2/6) | -2,5% |
| Thời lượng tham quan ×0,75 | 40,6 (16/0) | 21,1 (16/0) | 17,0 (11/0) | -1,4 (2/6) | -3,3% |
| Thời lượng tham quan ×1,25 | 42,3 (15/0) | 19,9 (15/1) | 16,8 (11/1) | -2,1 (0/10) | -2,5% |
| Thời gian di chuyển ×1,5 | 41,9 (16/0) | 22,8 (16/0) | 24,3 (12/0) | -3,2 (1/8) | -4,2% |
| Giờ giả định hẹp lại 1 giờ mỗi đầu | 54,4 (16/0) | 16,5 (15/1) | 17,4 (12/1) | -1,7 (2/8) | -2,2% |
| Không xếp bữa ăn | 30,9 (15/0) | 15,1 (16/0) | 15,4 (11/0) | -0,6 (0/7) | 3,1% |
| Trọng số di chuyển và chờ 0,5 | 34,8 (15/0) | 15,8 (14/1) | 9,5 (11/1) | -1,0 (2/8) | 12,1% |
| Trọng số di chuyển và chờ 2 | 47,7 (15/0) | 29,5 (16/0) | 28,6 (12/0) | -4,9 (1/8) | -4,9% |
| Trọng số độ nổi bật 0 | 37,2 (15/0) | 15,6 (15/0) | 16,8 (12/0) | -2,7 (0/7) | -3,0% |
| Trọng số độ nổi bật 10 | 40,0 (15/0) | 24,7 (16/0) | 17,9 (12/0) | -2,5 (0/8) | -0,6% |

- Trong cả 15 tình huống, GA hơn Greedy ở ít nhất 14 trên 16 khu vực và không kém ở khu vực nào; so với Greedy có tính điểm, GA kém nhiều nhất ở 1 khu vực. Kết luận không phụ thuộc vào một lựa chọn giả định hay trọng số cụ thể trong các mức đã thử.
- Tìm kiếm cục bộ cũng hơn GA ở nhiều khu vực hơn trong cả 15 tình huống, nên nhận xét ở trên không phải ngẫu nhiên của một cấu hình.
- Thời gian di chuyển lúc tăng lúc giảm tùy tình huống, đúng với cảnh báo không nói chung chung rằng GA giảm di chuyển.

# Phần 2: Thăm dò trên 5 thành phố

- **So với Greedy của đề cương**, GA có nghiệm Greedy cao hơn trung bình **10,6%** (từ 0,0% đến 25,8%); 1 bộ không cải thiện. GA di chuyển ít hơn ở 6 bộ nhưng nhiều hơn ở 8 bộ (p = 0,296).
- **So với Greedy có tính điểm**, GA cao hơn trung bình **5,4%** (từ 1,0% đến 12,4%) và di chuyển ít hơn 20,6%.
- **Khi mọi điểm có giá trị như nhau**, GA giảm di chuyển trung bình **5,4%** (p = 0,003), tính trên mỗi điểm là 8,3% (p < 0,001). Số điểm nhiều hơn ở 6 bộ, không có ý nghĩa thống kê (p = 0,172).
- Trên 10 bộ nhỏ có thể liệt kê hết, khoảng cách trung bình tới nghiệm tốt nhất là 0,09% với GA có nghiệm Greedy, 0,09% với GA khởi tạo ngẫu nhiên, 4,01% với Greedy có tính điểm và 5,33% với Greedy. Con số này chỉ đúng cho bộ 8 điểm; ở khu vực lớn GA còn cách nghiệm tốt nhất khá xa.

**Các giá trị p trong phần này không phải bằng chứng độc lập.** Bộ 10 điểm nằm trọn trong bộ 20, bộ 20 nằm trọn trong bộ 40. Gộp theo thành phố thì chỉ còn 5 đơn vị, và p nhỏ nhất có thể đạt là 0,0625:

| So sánh | Số thành phố | Cao hơn | Thấp hơn | p |
|---|---|---|---|---|
| GA có nghiệm Greedy so với Greedy, mục tiêu | 5 | 5 | 0 | 0,062 |
| GA có nghiệm Greedy so với Greedy có tính điểm, mục tiêu | 5 | 5 | 0 | 0,062 |
| GA có nghiệm Greedy so với Greedy, di chuyển/điểm, giá trị như nhau | 5 | 0 | 5 | 0,062 |

![Mức tăng giá trị mục tiêu](gain.svg)

## Cách đo

- **Dữ liệu:** địa điểm và giờ mở cửa từ place-service, ma trận thời gian từ OSRM, xuất ngày 23/12/2026 và đóng băng trong `ai-agent-eval/itinerary/instances` cùng `SHA256SUMS`. Tệp sai checksum làm chương trình dừng. Khi chạy không cần mạng hay cơ sở dữ liệu.
- **Bộ so sánh:** Hà Nội, Đà Nẵng, Huế, Hồ Chí Minh, Đà Lạt; mỗi nơi xin 10 điểm/1 ngày, 20 điểm/3 ngày, 40 điểm/5 ngày trong bán kính 20 km. Nơi không đủ điểm dùng số thật ghi trong bảng (Đà Nẵng 23, Đà Lạt 25).
- **Yêu cầu chung:** từ thứ Hai 11/01/2027, 08:00–21:00, nhịp vừa phải (tối đa 4 điểm/ngày), có bữa trưa và tối, sở thích di tích và thiên nhiên.
- **Các phương pháp:** *Greedy* là đối chứng của đề cương, luôn đến điểm khả thi gần nhất. *Greedy có tính điểm* chọn điểm khả thi có (điểm tham quan quy đổi − phút di chuyển − phút chờ) cao nhất, tính cả đường vòng ghé ăn nếu bữa ăn đến trước điểm đó. GA chạy hai kiểu: khởi tạo ngẫu nhiên và có nghiệm Greedy trong quần thể đầu, đúng như dịch vụ. Greedy có tính điểm không được đưa vào quần thể đầu.
- **Hai cấu hình:** *cấu hình của dịch vụ* dùng hàm mục tiêu dưới đây và tối đa 4 điểm/ngày. *Cấu hình giá trị như nhau* cho mỗi điểm đúng 30, bỏ phần nổi bật và sở thích, và bỏ giới hạn số điểm/ngày; giờ mở cửa và giờ kết thúc ngày vẫn giữ. Ở cấu hình đầu mọi phương pháp đều chạm trần 4 điểm/ngày nên số điểm không thể khác nhau.
- **Thứ tự thực hiện:** Greedy có tính điểm và cấu hình giá trị như nhau được thêm ngày 25/12/2026, sau khi đã biết kết quả so sánh đầu tiên, nhằm trả lời hai hạn chế của nó. Vì vậy cả hai được kiểm chứng lại ở Phần 1. Cách tính được chốt trước khi chạy và tham số GA không chỉnh lại.
- **Công bằng:** các phương pháp dùng chung ứng viên, ma trận, quy tắc bữa ăn và bộ giải mã. Tính hợp lệ do một bộ kiểm tra viết riêng xác nhận.
- **Hàm mục tiêu:** mỗi điểm tham quan được 30 + 5 × độ nổi bật + 20 nếu hợp sở thích ("điểm tham quan quy đổi"), trừ 1 cho mỗi phút di chuyển và mỗi phút chờ.
- **Lặp lại:** GA chạy 30 hạt giống (1–30) mỗi bộ. Hai loại Greedy là tất định, lặp 30 lần chỉ để đo thời gian. Giới hạn 2 giây của dịch vụ được tắt để kết quả tái lập được; số lần bị cắt vì thời gian: 0. Tổng số lần chạy của phần này là 6020, số lần vi phạm ràng buộc là 0. Hai lần chạy toàn bộ cho cùng mọi cột trừ thời gian.
- **Kiểm định:** Wilcoxon dấu-hạng, hai phía, tính chính xác, ghép cặp theo trung bình của từng bộ dữ liệu (Phần 1: từng khu vực).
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

## Kết quả với cấu hình của dịch vụ

Trung bình ± độ lệch chuẩn; không ghi độ lệch khi mọi lần chạy bằng nhau. Lần chạy GA lâu nhất trong mọi cấu hình mất 1792 ms.

| Bộ dữ liệu | Phương pháp | Mục tiêu | Điểm tham quan quy đổi | Số điểm | Di chuyển (phút) | Di chuyển/điểm | Chờ (phút) | Hợp lệ | Thời gian chạy (ms) |
|---|---|---|---|---|---|---|---|---|---|
| Hà Nội, 10 điểm/1 ngày | Greedy | 225,0 | 265,0 | 4 | 40,0 | 10,0 | 0,0 | 100% | 0,9 ± 1,8 |
|  | Greedy có tính điểm | 243,0 | 290,0 | 4 | 47,0 | 11,8 | 0,0 | 100% | 2,3 ± 2,4 |
|  | GA, khởi tạo ngẫu nhiên | 247,0 | 285,0 | 4 | 38,0 | 9,5 | 0,0 | 100% | 54,1 ± 32,2 |
|  | GA, có nghiệm Greedy | 247,0 ± 0,2 | 285,2 ± 0,9 | 4 | 38,2 ± 1,1 | 9,6 ± 0,3 | 0,0 | 100% | 30,5 ± 10,6 |
| Hà Nội, 20 điểm/3 ngày | Greedy | 579,0 | 715,0 | 12 | 136,0 | 11,3 | 0,0 | 100% | 0,1 ± 0,1 |
|  | Greedy có tính điểm | 648,0 | 845,0 | 12 | 197,0 | 16,4 | 0,0 | 100% | 3,3 ± 2,5 |
|  | GA, khởi tạo ngẫu nhiên | 689,0 ± 4,1 | 825,0 | 12 | 136,0 ± 4,1 | 11,3 ± 0,3 | 0,0 | 100% | 143,8 ± 86,9 |
|  | GA, có nghiệm Greedy | 689,9 ± 3,1 | 825,0 | 12 | 135,1 ± 3,1 | 11,3 ± 0,3 | 0,0 | 100% | 159,8 ± 80,7 |
| Hà Nội, 40 điểm/5 ngày | Greedy | 856,0 | 1150,0 | 20 | 238,0 | 11,9 | 56,0 | 100% | 0,1 ± 0,0 |
|  | Greedy có tính điểm | 1028,0 | 1350,0 | 20 | 322,0 | 16,1 | 0,0 | 100% | 4,7 ± 1,5 |
|  | GA, khởi tạo ngẫu nhiên | 1077,5 ± 8,0 | 1317,8 ± 2,8 | 20 | 240,3 ± 7,4 | 12,0 ± 0,4 | 0,0 | 100% | 488,0 ± 117,7 |
|  | GA, có nghiệm Greedy | 1076,9 ± 7,0 | 1317,2 ± 4,3 | 20 | 240,2 ± 6,3 | 12,0 ± 0,3 | 0,0 | 100% | 310,6 ± 77,8 |
| Đà Nẵng, 10 điểm/1 ngày | Greedy | 185,0 | 230,0 | 4 | 45,0 | 11,2 | 0,0 | 100% | 0,3 ± 0,0 |
|  | Greedy có tính điểm | 179,0 | 230,0 | 4 | 51,0 | 12,8 | 0,0 | 100% | 1,3 ± 0,1 |
|  | GA, khởi tạo ngẫu nhiên | 184,8 ± 0,8 | 229,8 ± 0,9 | 4 | 45,0 ± 0,4 | 11,3 ± 0,1 | 0,0 | 100% | 24,4 ± 7,6 |
|  | GA, có nghiệm Greedy | 185,0 | 230,0 | 4 | 45,0 | 11,2 | 0,0 | 100% | 21,9 ± 6,0 |
| Đà Nẵng, 20 điểm/3 ngày | Greedy | 457,0 | 595,0 | 12 | 138,0 | 11,5 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 411,0 | 665,0 | 12 | 254,0 | 21,2 | 0,0 | 100% | 2,0 ± 1,1 |
|  | GA, khởi tạo ngẫu nhiên | 462,4 ± 2,5 | 604,0 ± 11,8 | 12 | 141,6 ± 12,4 | 11,8 ± 1,0 | 0,0 | 100% | 155,0 ± 57,9 |
|  | GA, có nghiệm Greedy | 461,8 ± 1,0 | 595,0 | 12 | 133,2 ± 1,0 | 11,1 ± 0,1 | 0,0 | 100% | 103,2 ± 36,9 |
| Đà Nẵng, 23 điểm/5 ngày | Greedy | 616,0 | 980,0 | 20 | 364,0 | 18,2 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 609,0 | 1010,0 | 20 | 401,0 | 20,1 | 0,0 | 100% | 1,5 ± 0,3 |
|  | GA, khởi tạo ngẫu nhiên | 646,3 ± 9,5 | 1008,8 ± 9,1 | 20 | 362,5 ± 14,4 | 18,1 ± 0,7 | 0,0 | 100% | 400,2 ± 142,4 |
|  | GA, có nghiệm Greedy | 645,4 ± 5,3 | 1009,0 ± 5,5 | 20 | 363,6 ± 7,3 | 18,2 ± 0,4 | 0,0 | 100% | 264,2 ± 103,9 |
| Huế, 10 điểm/1 ngày | Greedy | 233,0 | 270,0 | 4 | 37,0 | 9,2 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 242,0 | 280,0 | 4 | 38,0 | 9,5 | 0,0 | 100% | 0,1 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 248,0 | 275,0 | 4 | 27,0 | 6,8 | 0,0 | 100% | 34,7 ± 8,3 |
|  | GA, có nghiệm Greedy | 248,0 | 275,0 | 4 | 27,0 | 6,8 | 0,0 | 100% | 45,2 ± 8,9 |
| Huế, 20 điểm/3 ngày | Greedy | 650,0 | 775,0 | 12 | 125,0 | 10,4 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 669,0 | 815,0 | 12 | 146,0 | 12,2 | 0,0 | 100% | 0,7 ± 0,2 |
|  | GA, khởi tạo ngẫu nhiên | 676,4 ± 1,4 | 809,2 ± 6,2 | 12 | 132,8 ± 6,5 | 11,1 ± 0,5 | 0,0 | 100% | 292,4 ± 93,3 |
|  | GA, có nghiệm Greedy | 675,4 ± 3,2 | 804,5 ± 7,5 | 12 | 129,1 ± 6,7 | 10,8 ± 0,6 | 0,0 | 100% | 200,9 ± 74,2 |
| Huế, 40 điểm/5 ngày | Greedy | 894,0 | 1075,0 | 20 | 181,0 | 9,1 | 0,0 | 100% | 0,1 ± 0,0 |
|  | Greedy có tính điểm | 992,0 | 1310,0 | 20 | 318,0 | 15,9 | 0,0 | 100% | 1,9 ± 0,7 |
|  | GA, khởi tạo ngẫu nhiên | 1031,0 ± 6,8 | 1268,7 ± 9,8 | 20 | 237,7 ± 10,2 | 11,9 ± 0,5 | 0,0 | 100% | 424,8 ± 123,7 |
|  | GA, có nghiệm Greedy | 1030,7 ± 5,7 | 1270,0 ± 9,6 | 20 | 239,3 ± 9,2 | 12,0 ± 0,5 | 0,0 | 100% | 309,6 ± 80,6 |
| Hồ Chí Minh, 10 điểm/1 ngày | Greedy | 186,0 | 220,0 | 4 | 34,0 | 8,5 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 211,0 | 260,0 | 4 | 49,0 | 12,2 | 0,0 | 100% | 0,1 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 214,0 | 260,0 | 4 | 46,0 | 11,5 | 0,0 | 100% | 18,1 ± 1,4 |
|  | GA, có nghiệm Greedy | 214,0 | 260,0 | 4 | 46,0 | 11,5 | 0,0 | 100% | 20,6 ± 5,5 |
| Hồ Chí Minh, 20 điểm/3 ngày | Greedy | 542,0 | 660,0 | 12 | 118,0 | 9,8 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 565,0 | 730,0 | 12 | 165,0 | 13,8 | 0,0 | 100% | 0,5 ± 0,2 |
|  | GA, khởi tạo ngẫu nhiên | 587,0 ± 4,0 | 728,0 ± 3,9 | 12 | 141,0 ± 3,8 | 11,7 ± 0,3 | 0,0 | 100% | 141,0 ± 54,2 |
|  | GA, có nghiệm Greedy | 586,3 ± 3,3 | 727,7 ± 4,3 | 12 | 141,4 ± 4,6 | 11,8 ± 0,4 | 0,0 | 100% | 162,0 ± 67,7 |
| Hồ Chí Minh, 40 điểm/5 ngày | Greedy | 851,0 | 1070,0 | 20 | 219,0 | 10,9 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 888,0 | 1155,0 | 20 | 267,0 | 13,3 | 0,0 | 100% | 1,9 ± 0,4 |
|  | GA, khởi tạo ngẫu nhiên | 917,7 ± 5,8 | 1147,7 ± 4,1 | 20 | 230,0 ± 6,9 | 11,5 ± 0,3 | 0,0 | 100% | 312,2 ± 52,5 |
|  | GA, có nghiệm Greedy | 919,3 ± 5,9 | 1148,0 ± 4,8 | 20 | 228,7 ± 5,9 | 11,4 ± 0,3 | 0,0 | 100% | 318,9 ± 95,6 |
| Đà Lạt, 10 điểm/1 ngày | Greedy | 154,0 | 200,0 | 4 | 46,0 | 11,5 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 159,0 | 245,0 | 4 | 86,0 | 21,5 | 0,0 | 100% | 0,1 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 178,0 | 245,0 | 4 | 67,0 | 16,8 | 0,0 | 100% | 29,2 ± 6,3 |
|  | GA, có nghiệm Greedy | 178,0 | 245,0 | 4 | 67,0 | 16,8 | 0,0 | 100% | 25,5 ± 7,5 |
| Đà Lạt, 20 điểm/3 ngày | Greedy | 413,0 | 585,0 | 12 | 150,0 | 12,5 | 22,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 443,0 | 625,0 | 12 | 182,0 | 15,2 | 0,0 | 100% | 0,6 ± 0,1 |
|  | GA, khởi tạo ngẫu nhiên | 471,6 ± 2,8 | 625,0 | 12 | 153,4 ± 2,8 | 12,8 ± 0,2 | 0,0 | 100% | 154,4 ± 49,4 |
|  | GA, có nghiệm Greedy | 471,9 ± 2,4 | 625,0 | 12 | 153,1 ± 2,4 | 12,8 ± 0,2 | 0,0 | 100% | 124,7 ± 38,8 |
| Đà Lạt, 25 điểm/5 ngày | Greedy | 622,0 | 955,0 | 20 | 311,0 | 15,6 | 22,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 618,0 | 1010,0 | 20 | 392,0 | 19,6 | 0,0 | 100% | 1,3 ± 0,5 |
|  | GA, khởi tạo ngẫu nhiên | 690,2 ± 5,7 | 978,3 ± 2,4 | 20 | 288,1 ± 5,7 | 14,4 ± 0,3 | 0,0 | 100% | 301,1 ± 90,1 |
|  | GA, có nghiệm Greedy | 691,7 ± 4,9 | 976,5 ± 2,3 | 20 | 284,8 ± 5,1 | 14,2 ± 0,3 | 0,0 | 100% | 235,8 ± 65,4 |

![Phút di chuyển trên mỗi điểm](travel.svg)

Greedy phải chờ ở: Hà Nội, 40 điểm/5 ngày; Đà Lạt, 20 điểm/3 ngày; Đà Lạt, 25 điểm/5 ngày. GA không có thời gian chờ ở bộ nào.

Greedy có tính điểm đạt mục tiêu cao hơn Greedy (p = 0,022) nhưng thấp hơn ở 4 bộ: nó chạy theo điểm có giá trị cao nên đi xa hơn ở mọi bộ.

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
| GA, có nghiệm Greedy so với Greedy có tính điểm | Mục tiêu | 27,76 | 15 | 0 | 0 | <0,001 | có |
| GA, có nghiệm Greedy so với Greedy có tính điểm | Điểm tham quan quy đổi | -15,13 | 0 | 11 | 4 | <0,001 | có |
| GA, có nghiệm Greedy so với Greedy có tính điểm | Số điểm | 0,00 | 0 | 0 | 15 | 1,000 | không |
| GA, có nghiệm Greedy so với Greedy có tính điểm | Di chuyển | -42,89 | 0 | 15 | 0 | <0,001 | có |
| GA, có nghiệm Greedy so với Greedy có tính điểm | Di chuyển/điểm | -3,34 | 0 | 15 | 0 | <0,001 | có |
| GA, có nghiệm Greedy so với Greedy có tính điểm | Chờ | 0,00 | 0 | 0 | 15 | 1,000 | không |
| Greedy có tính điểm so với Greedy | Mục tiêu | 29,47 | 11 | 4 | 0 | 0,022 | có |
| Greedy có tính điểm so với Greedy | Điểm tham quan quy đổi | 71,67 | 14 | 0 | 1 | <0,001 | có |
| Greedy có tính điểm so với Greedy | Số điểm | 0,00 | 0 | 0 | 15 | 1,000 | không |
| Greedy có tính điểm so với Greedy | Di chuyển | 48,87 | 15 | 0 | 0 | <0,001 | có |
| Greedy có tính điểm so với Greedy | Di chuyển/điểm | 3,98 | 15 | 0 | 0 | <0,001 | có |
| Greedy có tính điểm so với Greedy | Chờ | -6,67 | 0 | 3 | 12 | 0,250 | không |
| GA, có nghiệm Greedy so với GA, khởi tạo ngẫu nhiên | Mục tiêu | 0,03 | 5 | 7 | 3 | 0,952 | không |

### So với nghiệm tốt nhất

Nghiệm tốt nhất tìm bằng cách thử mọi thứ tự của tối đa 8 điểm qua cùng bộ giải mã, nên là tối ưu trong không gian mà mọi phương pháp ở đây tìm kiếm, không phải trên mọi lịch trình có thể nghĩ ra. "Số lần đạt" là tỉ lệ lần chạy bằng nghiệm này.

| Bộ dữ liệu | Tối ưu | Greedy: khoảng cách | Greedy: số lần đạt | Greedy có tính điểm: khoảng cách | Greedy có tính điểm: số lần đạt | GA, khởi tạo ngẫu nhiên: khoảng cách | GA, khởi tạo ngẫu nhiên: số lần đạt | GA, có nghiệm Greedy: khoảng cách | GA, có nghiệm Greedy: số lần đạt |
|---|---|---|---|---|---|---|---|---|---|
| Hà Nội, 8 điểm/1 ngày | 246 | 0,41% | 0% | 1,22% | 0% | 0,00% | 100% | 0,00% | 100% |
| Hà Nội, 8 điểm/2 ngày | 450 | 2,22% | 0% | 3,33% | 0% | 0,33% | 27% | 0,36% | 20% |
| Đà Nẵng, 8 điểm/1 ngày | 185 | 0,00% | 100% | 3,24% | 0% | 0,04% | 97% | 0,00% | 100% |
| Đà Nẵng, 8 điểm/2 ngày | 251 | 3,59% | 0% | 5,18% | 0% | 0,32% | 20% | 0,36% | 10% |
| Huế, 8 điểm/1 ngày | 248 | 4,44% | 0% | 2,42% | 0% | 0,00% | 100% | 0,00% | 100% |
| Huế, 8 điểm/2 ngày | 464 | 3,88% | 0% | 2,80% | 0% | 0,00% | 100% | 0,00% | 100% |
| Hồ Chí Minh, 8 điểm/1 ngày | 214 | 13,08% | 0% | 1,40% | 0% | 0,00% | 100% | 0,00% | 100% |
| Hồ Chí Minh, 8 điểm/2 ngày | 398 | 1,01% | 0% | 1,26% | 0% | 0,03% | 90% | 0,08% | 80% |
| Đà Lạt, 8 điểm/1 ngày | 178 | 13,48% | 0% | 10,67% | 0% | 0,00% | 100% | 0,00% | 100% |
| Đà Lạt, 8 điểm/2 ngày | 304 | 11,18% | 0% | 8,55% | 0% | 0,18% | 57% | 0,15% | 57% |

## Kết quả khi mọi điểm có giá trị như nhau

Mục tiêu ở đây là 30 × số điểm − phút di chuyển − phút chờ, nên không so được với mục tiêu ở phần trên.

| Bộ dữ liệu | Phương pháp | Mục tiêu | Số điểm | Di chuyển (phút) | Di chuyển/điểm | Chờ (phút) | Hợp lệ | Thời gian chạy (ms) |
|---|---|---|---|---|---|---|---|---|
| Hà Nội, 10 điểm/1 ngày | Greedy | 129,0 | 6 | 51,0 | 8,5 | 0,0 | 100% | 0,5 ± 0,7 |
|  | Greedy có tính điểm | 129,0 | 6 | 51,0 | 8,5 | 0,0 | 100% | 2,1 ± 1,8 |
|  | GA, khởi tạo ngẫu nhiên | 148,8 ± 1,1 | 7 | 61,2 ± 1,1 | 8,7 ± 0,2 | 0,0 | 100% | 45,1 ± 32,9 |
|  | GA, có nghiệm Greedy | 148,9 ± 1,0 | 7 | 61,1 ± 1,0 | 8,7 ± 0,1 | 0,0 | 100% | 22,9 ± 8,5 |
| Hà Nội, 20 điểm/3 ngày | Greedy | 346,0 | 19 | 221,0 | 11,6 | 3,0 | 100% | 0,1 ± 0,0 |
|  | Greedy có tính điểm | 365,0 | 18 | 175,0 | 9,7 | 0,0 | 100% | 1,7 ± 0,7 |
|  | GA, khởi tạo ngẫu nhiên | 393,9 ± 5,8 | 19,2 ± 0,4 | 181,1 ± 14,4 | 9,4 ± 0,6 | 0,0 | 100% | 162,2 ± 55,4 |
|  | GA, có nghiệm Greedy | 394,0 ± 5,0 | 19,1 ± 0,3 | 179,0 ± 11,9 | 9,4 ± 0,5 | 0,0 | 100% | 219,8 ± 75,9 |
| Hà Nội, 40 điểm/5 ngày | Greedy | 719,0 | 38 | 389,0 | 10,2 | 32,0 | 100% | 0,2 ± 0,0 |
|  | Greedy có tính điểm | 753,0 | 38 | 387,0 | 10,2 | 0,0 | 100% | 2,9 ± 1,1 |
|  | GA, khởi tạo ngẫu nhiên | 773,4 ± 14,4 | 39,3 ± 0,7 | 405,6 ± 26,3 | 10,3 ± 0,5 | 0,0 | 100% | 753,4 ± 140,6 |
|  | GA, có nghiệm Greedy | 789,3 ± 13,4 | 38,9 ± 0,8 | 376,7 ± 28,4 | 9,7 ± 0,6 | 0,0 | 100% | 883,4 ± 274,3 |
| Đà Nẵng, 10 điểm/1 ngày | Greedy | 136,0 | 7 | 74,0 | 10,6 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 136,0 | 7 | 74,0 | 10,6 | 0,0 | 100% | 0,1 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 143,8 ± 0,9 | 7 | 66,2 ± 0,9 | 9,5 ± 0,1 | 0,0 | 100% | 23,7 ± 4,2 |
|  | GA, có nghiệm Greedy | 143,8 ± 0,9 | 7 | 66,2 ± 0,9 | 9,5 ± 0,1 | 0,0 | 100% | 24,2 ± 4,1 |
| Đà Nẵng, 20 điểm/3 ngày | Greedy | 254,0 | 19 | 316,0 | 16,6 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 254,0 | 19 | 316,0 | 16,6 | 0,0 | 100% | 0,6 ± 0,2 |
|  | GA, khởi tạo ngẫu nhiên | 279,2 ± 11,7 | 18,2 ± 0,4 | 267,8 ± 23,8 | 14,7 ± 0,9 | 0,0 | 100% | 215,5 ± 78,2 |
|  | GA, có nghiệm Greedy | 289,9 ± 3,8 | 18 | 250,1 ± 3,8 | 13,9 ± 0,2 | 0,0 | 100% | 231,8 ± 87,0 |
| Đà Nẵng, 23 điểm/5 ngày | Greedy | 152,0 | 23 | 538,0 | 23,4 | 0,0 | 100% | 0,1 ± 0,0 |
|  | Greedy có tính điểm | 152,0 | 23 | 538,0 | 23,4 | 0,0 | 100% | 0,8 ± 0,1 |
|  | GA, khởi tạo ngẫu nhiên | 196,1 ± 8,6 | 23 | 493,9 ± 8,6 | 21,5 ± 0,4 | 0,0 | 100% | 372,6 ± 109,7 |
|  | GA, có nghiệm Greedy | 199,9 ± 8,6 | 23 | 490,1 ± 8,6 | 21,3 ± 0,4 | 0,0 | 100% | 345,1 ± 98,4 |
| Huế, 10 điểm/1 ngày | Greedy | 141,0 | 7 | 69,0 | 9,9 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 141,0 | 7 | 69,0 | 9,9 | 0,0 | 100% | 0,1 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 147,8 ± 0,8 | 7 | 62,2 ± 0,8 | 8,9 ± 0,1 | 0,0 | 100% | 24,1 ± 3,9 |
|  | GA, có nghiệm Greedy | 147,4 ± 1,2 | 7 | 62,6 ± 1,2 | 8,9 ± 0,2 | 0,0 | 100% | 26,4 ± 7,5 |
| Huế, 20 điểm/3 ngày | Greedy | 340,0 | 20 | 260,0 | 13,0 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 362,0 | 20 | 238,0 | 11,9 | 0,0 | 100% | 0,6 ± 0,2 |
|  | GA, khởi tạo ngẫu nhiên | 372,5 ± 4,4 | 20 | 227,5 ± 4,4 | 11,4 ± 0,2 | 0,0 | 100% | 172,7 ± 64,0 |
|  | GA, có nghiệm Greedy | 377,3 ± 3,0 | 20 | 222,7 ± 3,0 | 11,1 ± 0,2 | 0,0 | 100% | 161,8 ± 68,7 |
| Huế, 40 điểm/5 ngày | Greedy | 764,0 | 37 | 346,0 | 9,4 | 0,0 | 100% | 0,1 ± 0,0 |
|  | Greedy có tính điểm | 748,0 | 37 | 362,0 | 9,8 | 0,0 | 100% | 1,8 ± 0,2 |
|  | GA, khởi tạo ngẫu nhiên | 736,4 ± 30,1 | 37,7 ± 0,7 | 393,6 ± 32,2 | 10,4 ± 0,8 | 0,0 | 100% | 1178,0 ± 269,0 |
|  | GA, có nghiệm Greedy | 791,5 ± 8,2 | 37,3 ± 0,4 | 326,5 ± 10,7 | 8,8 ± 0,2 | 0,0 | 100% | 877,0 ± 288,2 |
| Hồ Chí Minh, 10 điểm/1 ngày | Greedy | 157,0 | 7 | 53,0 | 7,6 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 157,0 | 7 | 53,0 | 7,6 | 0,0 | 100% | 0,1 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 184,0 ± 0,7 | 8 | 56,0 ± 0,7 | 7,0 ± 0,1 | 0,0 | 100% | 30,2 ± 7,0 |
|  | GA, có nghiệm Greedy | 183,9 ± 0,7 | 8 | 56,1 ± 0,7 | 7,0 ± 0,1 | 0,0 | 100% | 30,0 ± 6,4 |
| Hồ Chí Minh, 20 điểm/3 ngày | Greedy | 396,0 | 20 | 195,0 | 9,8 | 9,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 410,0 | 20 | 190,0 | 9,5 | 0,0 | 100% | 0,6 ± 0,3 |
|  | GA, khởi tạo ngẫu nhiên | 416,5 ± 3,5 | 20 | 183,5 ± 3,5 | 9,2 ± 0,2 | 0,0 | 100% | 155,3 ± 32,7 |
|  | GA, có nghiệm Greedy | 418,8 ± 3,7 | 20 | 181,2 ± 3,7 | 9,1 ± 0,2 | 0,0 | 100% | 164,9 ± 53,5 |
| Hồ Chí Minh, 40 điểm/5 ngày | Greedy | 851,0 | 40 | 349,0 | 8,7 | 0,0 | 100% | 0,1 ± 0,0 |
|  | Greedy có tính điểm | 834,0 | 40 | 366,0 | 9,2 | 0,0 | 100% | 2,6 ± 0,6 |
|  | GA, khởi tạo ngẫu nhiên | 838,3 ± 11,3 | 40 | 361,7 ± 11,3 | 9,0 ± 0,3 | 0,0 | 100% | 613,4 ± 152,3 |
|  | GA, có nghiệm Greedy | 863,2 ± 7,6 | 40 | 336,8 ± 7,6 | 8,4 ± 0,2 | 0,0 | 100% | 323,6 ± 122,1 |
| Đà Lạt, 10 điểm/1 ngày | Greedy | 139,0 | 7 | 71,0 | 10,1 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 139,0 | 7 | 71,0 | 10,1 | 0,0 | 100% | 0,1 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 158,4 ± 0,8 | 8 | 81,6 ± 0,8 | 10,2 ± 0,1 | 0,0 | 100% | 30,0 ± 7,8 |
|  | GA, có nghiệm Greedy | 158,5 ± 0,6 | 8 | 81,5 ± 0,6 | 10,2 ± 0,1 | 0,0 | 100% | 29,9 ± 6,3 |
| Đà Lạt, 20 điểm/3 ngày | Greedy | 280,0 | 20 | 320,0 | 16,0 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 280,0 | 20 | 320,0 | 16,0 | 0,0 | 100% | 0,6 ± 0,4 |
|  | GA, khởi tạo ngẫu nhiên | 309,1 ± 4,1 | 20 | 290,9 ± 4,1 | 14,5 ± 0,2 | 0,0 | 100% | 204,9 ± 83,5 |
|  | GA, có nghiệm Greedy | 309,2 ± 4,4 | 20 | 290,8 ± 4,4 | 14,5 ± 0,2 | 0,0 | 100% | 198,2 ± 62,3 |
| Đà Lạt, 25 điểm/5 ngày | Greedy | 263,0 | 25 | 487,0 | 19,5 | 0,0 | 100% | 0,0 ± 0,0 |
|  | Greedy có tính điểm | 279,0 | 25 | 471,0 | 18,8 | 0,0 | 100% | 0,8 ± 0,0 |
|  | GA, khởi tạo ngẫu nhiên | 312,8 ± 10,9 | 25 | 437,2 ± 10,9 | 17,5 ± 0,4 | 0,0 | 100% | 444,4 ± 130,9 |
|  | GA, có nghiệm Greedy | 311,0 ± 10,1 | 25 | 439,0 ± 10,1 | 17,6 ± 0,4 | 0,0 | 100% | 414,7 ± 152,1 |

![Phút di chuyển trên mỗi điểm khi mọi điểm có giá trị như nhau](travel-equal.svg)

- GA có nghiệm Greedy di chuyển ít hơn Greedy ở 12 bộ. Ba bộ di chuyển nhiều hơn (Hà Nội, 10 điểm/1 ngày; Hồ Chí Minh, 10 điểm/1 ngày; Đà Lạt, 10 điểm/1 ngày) đều là bộ mà GA xếp được nhiều điểm hơn.
- Số điểm: GA nhiều hơn ở 6 bộ, bằng ở 8 bộ và ít hơn ở Đà Nẵng, 20 điểm/3 ngày. Ở bộ đó GA xếp ít hơn trung bình 1,0 điểm nhưng bớt được 66 phút di chuyển, đúng với mức 30 cho mỗi điểm.
- GA khởi tạo ngẫu nhiên thua Greedy ở Huế, 40 điểm/5 ngày; Hồ Chí Minh, 40 điểm/5 ngày. Với bài toán lớn hơn, tham số đã chọn chưa đủ để tìm từ đầu, nên việc đưa nghiệm Greedy vào quần thể đầu có ích ở đây; ở cấu hình của dịch vụ thì không thấy khác biệt.

### Kiểm định

| So sánh | Chỉ số | Chênh lệch trung bình | Cao hơn | Thấp hơn | Bằng | p | Khác biệt ở mức 5% |
|---|---|---|---|---|---|---|---|
| GA, khởi tạo ngẫu nhiên so với Greedy | Mục tiêu | 22,94 | 13 | 2 | 0 | 0,004 | có |
| GA, khởi tạo ngẫu nhiên so với Greedy | Số điểm | 0,29 | 6 | 1 | 8 | 0,078 | không |
| GA, khởi tạo ngẫu nhiên so với Greedy | Di chuyển | -11,27 | 6 | 9 | 0 | 0,229 | không |
| GA, khởi tạo ngẫu nhiên so với Greedy | Di chuyển/điểm | -0,84 | 5 | 10 | 0 | 0,015 | có |
| GA, khởi tạo ngẫu nhiên so với Greedy | Chờ | -2,93 | 0 | 3 | 12 | 0,250 | không |
| GA, có nghiệm Greedy so với Greedy | Mục tiêu | 30,64 | 15 | 0 | 0 | <0,001 | có |
| GA, có nghiệm Greedy so với Greedy | Số điểm | 0,22 | 6 | 1 | 8 | 0,172 | không |
| GA, có nghiệm Greedy so với Greedy | Di chuyển | -21,24 | 3 | 12 | 0 | 0,003 | có |
| GA, có nghiệm Greedy so với Greedy | Di chuyển/điểm | -1,12 | 2 | 13 | 0 | <0,001 | có |
| GA, có nghiệm Greedy so với Greedy | Chờ | -2,93 | 0 | 3 | 12 | 0,250 | không |
| GA, có nghiệm Greedy so với Greedy có tính điểm | Mục tiêu | 25,84 | 15 | 0 | 0 | <0,001 | có |
| GA, có nghiệm Greedy so với Greedy có tính điểm | Số điểm | 0,28 | 6 | 1 | 8 | 0,125 | không |
| GA, có nghiệm Greedy so với Greedy có tính điểm | Di chuyển | -17,38 | 4 | 11 | 0 | 0,012 | có |
| GA, có nghiệm Greedy so với Greedy có tính điểm | Di chuyển/điểm | -0,91 | 2 | 13 | 0 | <0,001 | có |
| GA, có nghiệm Greedy so với Greedy có tính điểm | Chờ | 0,00 | 0 | 0 | 15 | 1,000 | không |
| GA, có nghiệm Greedy so với GA, khởi tạo ngẫu nhiên | Mục tiêu | 7,71 | 11 | 3 | 1 | 0,016 | có |

### So với nghiệm tốt nhất

Cột "kém tối ưu" tính bằng đơn vị mục tiêu, không phải phần trăm, vì có bộ mà nghiệm tối ưu âm. Trung bình Greedy kém 15,8, GA có nghiệm Greedy kém 0,3.

| Bộ dữ liệu | Tối ưu | Greedy: kém tối ưu | Greedy: số lần đạt | Greedy có tính điểm: kém tối ưu | Greedy có tính điểm: số lần đạt | GA, khởi tạo ngẫu nhiên: kém tối ưu | GA, khởi tạo ngẫu nhiên: số lần đạt | GA, có nghiệm Greedy: kém tối ưu | GA, có nghiệm Greedy: số lần đạt |
|---|---|---|---|---|---|---|---|---|---|
| Hà Nội, 8 điểm/1 ngày | 84 | 8,0 | 0% | 8,0 | 0% | 0,0 | 100% | 0,0 | 100% |
| Hà Nội, 8 điểm/2 ngày | 103 | 8,0 | 0% | 8,0 | 0% | 0,2 | 93% | 0,4 | 87% |
| Đà Nẵng, 8 điểm/1 ngày | 92 | 8,0 | 0% | 8,0 | 0% | 0,0 | 97% | 0,0 | 100% |
| Đà Nẵng, 8 điểm/2 ngày | -19 | 20,0 | 0% | 20,0 | 0% | 0,0 | 100% | 0,1 | 97% |
| Huế, 8 điểm/1 ngày | 144 | 18,0 | 0% | 18,0 | 0% | 0,6 | 40% | 0,4 | 60% |
| Huế, 8 điểm/2 ngày | 150 | 31,0 | 0% | 31,0 | 0% | 0,4 | 63% | 0,4 | 60% |
| Hồ Chí Minh, 8 điểm/1 ngày | 162 | 28,0 | 0% | 28,0 | 0% | 1,0 | 57% | 0,9 | 60% |
| Hồ Chí Minh, 8 điểm/2 ngày | 155 | 6,0 | 0% | 6,0 | 0% | 0,0 | 97% | 0,0 | 100% |
| Đà Lạt, 8 điểm/1 ngày | 128 | 22,0 | 0% | 22,0 | 0% | 0,5 | 97% | 0,0 | 100% |
| Đà Lạt, 8 điểm/2 ngày | 77 | 9,0 | 0% | 9,0 | 0% | 0,5 | 53% | 0,7 | 40% |

# Phần 3: Thử thêm tìm kiếm cục bộ vào GA

Phần kiểm chứng cho thấy GA không hơn tìm kiếm cục bộ, nên nhóm thử kết hợp hai cách (memetic algorithm). Thử nghiệm được thiết kế **sau** khi đã thấy kết quả của các khu vực này. Vì vậy đây là thăm dò, và không đủ để khẳng định GA lai tốt hơn trên khu vực mới.

## Cách làm

- **GA lai:** sau mỗi thế hệ, các cá thể tốt nhất có giá trị mục tiêu khác nhau được cải thiện bằng tìm kiếm cục bộ, với đúng ba phép đột biến của GA.
- **Đối chứng bỏ lai ghép:** giống GA lai nhưng cá thể con chỉ là bản sao đã đột biến. Đối chứng này cho biết phép lai ghép đóng góp gì.
- **Cùng ngân sách:** với mỗi khu vực và hạt giống, mọi phương pháp được giải mã đúng số thứ tự mà GA hiện tại đã dùng.
- **Chọn tham số:** 27 cấu hình cho mỗi biến thể, 10 hạt giống, trên các bộ 20 và 40 điểm của 7 thành phố cũ. Khi chấm một thành phố cũ, tham số chỉ được chọn từ các thành phố còn lại. Lần nào GA lai cũng chọn cùng một cấu hình: quần thể 20, cải thiện 5 cá thể, mỗi cá thể 200 bước.
- **Chấm điểm:** 18 khu vực, gồm 7 thành phố cũ (10 hạt giống) và 11 khu vực kiểm chứng (30 hạt giống). Đơn vị phân tích là khu vực. Mọi lịch trình đều hợp lệ; 5280 lịch trình ở 11 khu vực kiểm chứng còn được chương trình Python tính lại.

## Kết quả

| Cấu hình | GA lai so với | Chênh lệch trung bình | Hơn | Kém | Bằng | p | p Holm |
|---|---|---|---|---|---|---|---|
| Dịch vụ | GA hiện tại | 3,44 | 11 | 0 | 7 | <0,001 | 0,005 |
| Dịch vụ | Tìm kiếm cục bộ | 0,32 | 7 | 3 | 8 | 0,375 | 0,750 |
| Dịch vụ | GA lai bỏ lai ghép | -0,30 | 3 | 5 | 10 | 0,195 | 0,586 |
| Giá trị như nhau | GA hiện tại | 6,81 | 14 | 0 | 4 | <0,001 | <0,001 |
| Giá trị như nhau | Tìm kiếm cục bộ | 2,10 | 11 | 3 | 4 | 0,017 | 0,066 |
| Giá trị như nhau | GA lai bỏ lai ghép | 0,42 | 7 | 4 | 7 | 0,377 | 0,750 |

"Hơn", "Kém" và "Bằng" là số khu vực. p Holm hiệu chỉnh cho sáu phép so sánh trong bảng.

- **So với GA hiện tại:** GA lai tốt hơn ở cả hai cấu hình và không kém ở khu vực nào. Trên 11 khu vực kiểm chứng, thời gian chạy trung bình là 163 ms so với 176 ms.
- **So với tìm kiếm cục bộ:** chưa thấy khác biệt ở cấu hình của dịch vụ (p = 0,750). Ở cấu hình giá trị như nhau, khác biệt chỉ có ý nghĩa khi chưa hiệu chỉnh (p = 0,017, sau hiệu chỉnh p = 0,066).
- **Vai trò của lai ghép:** bỏ lai ghép không làm kết quả kém đi một cách rõ rệt. Vì vậy chưa có bằng chứng rằng phần cải thiện đến từ lai ghép, là phép đặc trưng của GA.
- **Khi tăng ngân sách** lên 19700 lần thử cho mọi phương pháp trên 11 khu vực kiểm chứng, GA lai hơn/kém/bằng tìm kiếm cục bộ ở 2/1/8 khu vực với cấu hình của dịch vụ và 7/0/4 với cấu hình giá trị như nhau.

## Các bộ lớn nhất

Khoảng cách trung bình tới nghiệm tốt nhất từng biết, ở 4 bộ có từ 35 điểm:

| Cấu hình | Khu vực | GA hiện tại | Tìm kiếm cục bộ | GA lai | GA lai bỏ lai ghép |
|---|---|---|---|---|---|
| Dịch vụ | Huế, 40 điểm | 2,2% | 0,8% | 1,0% | 0,7% |
|  | Hà Nội, 40 điểm | 2,0% | 0,6% | 1,0% | 0,7% |
|  | Hồ Chí Minh, 40 điểm | 2,0% | 0,8% | 1,0% | 1,0% |
|  | Bắc Ninh, 35 điểm | 8,1% | 3,3% | 3,9% | 3,1% |
| Giá trị như nhau | Huế, 40 điểm | 2,5% | 1,6% | 2,0% | 1,9% |
|  | Hà Nội, 40 điểm | 4,1% | 1,5% | 1,9% | 2,0% |
|  | Hồ Chí Minh, 40 điểm | 1,8% | 0,9% | 1,4% | 1,4% |
|  | Bắc Ninh, 35 điểm | 30,6% | 17,0% | 17,6% | 17,2% |

- Ở cả 4 bộ này, GA lai tốt hơn GA hiện tại nhưng kém tìm kiếm cục bộ, trong cả hai cấu hình. Ở các bộ nhỏ hơn, tính theo khu vực, GA lai không kém tìm kiếm cục bộ ở nơi nào.
- Mốc 35 điểm được chọn sau khi xem kết quả và chỉ có 4 khu vực, nên đây là một nhận xét để kiểm tra tiếp, không phải kết luận.

**Quyết định:** không thay GA trong dịch vụ, vì GA lai chưa cho thấy tốt hơn tìm kiếm cục bộ. Muốn đi tiếp cần đề cương mới, công bố trước khi chạy, và các khu vực mới có nhiều điểm.

# Hạn chế

- **Quy mô kiểm chứng:** 11 khu vực, trong đó 9 khu vực chỉ có một ngày. Bằng chứng về lịch trình nhiều ngày ở khu vực mới còn ít, và cỡ mẫu này khó phát hiện khác biệt nhỏ.
- **Thứ tự thời gian của đề cương:** đề cương được viết trước khi chạy nhưng không đăng ký ở bên thứ ba. SHA-256 chỉ chứng minh tệp không bị sửa so với bản mà chương trình đang giữ.
- **Dữ liệu giả định:** xem phần Chất lượng dữ liệu. Dữ liệu bộ đầu được đóng băng trước khi 9 nơi được rà soát lại theo trang chính thức.
- **Hàm mục tiêu do nhóm đặt ra:** điểm nổi bật, sở thích và mức 30 mỗi điểm chưa được đối chiếu với đánh giá của người dùng thật. "Tốt hơn" trong báo cáo là tốt hơn theo hàm này.
- **Thời gian di chuyển:** giả định đi ô tô, không theo giờ cao điểm; phần độ nhạy chỉ thử tăng đều 1,5 lần.
- **Đối chứng:** chưa so với bộ giải chính xác hay thuật toán chuyên dụng cho bài toán team orienteering có khung giờ.
- **Tham số GA** được chỉnh trên Ninh Bình và Nha Trang, là các bộ nhỏ, nên có thể chưa phù hợp với bài toán lớn.
- **GA lai (Phần 3)** được thiết kế và chấm trên các khu vực đã biết kết quả của GA và tìm kiếm cục bộ, nên cần dữ liệu mới để xác nhận.
- **Các giá trị p ở Phần 2** không hiệu chỉnh nhiều lần kiểm định và không độc lập.

# Câu hỏi hội đồng có thể đặt ra

1. **Vì sao không dùng Greedy cho đơn giản?** Vì chất lượng thấp hơn rõ rệt trên khu vực mới (24,4%, p = 0,012), trong khi GA chỉ mất trung bình 159 ms mỗi lịch trình khi đo trên máy phát triển.
2. **Có phải đối chứng quá yếu?** Greedy gần nhất là đối chứng trong đề cương. Nhóm thêm Greedy có tính điểm, dùng đúng thông tin GA dùng, và GA vẫn hơn 9,1% (p = 0,007).
3. **GA hơn gì việc thử ngẫu nhiên?** Với cùng số lần thử, GA tốt hơn có ý nghĩa (p = 0,039).
4. **Vì sao chọn GA mà không phải tìm kiếm cục bộ?** GA là phương pháp đã đăng ký trong đề cương. Kết quả không cho thấy GA tốt hơn tìm kiếm cục bộ, và ở khu vực lớn còn kém hơn. Nhóm báo cáo điều này và đã thử kết hợp hai cách (Phần 3): GA lai hơn GA hiện tại, nhưng chưa cho thấy hơn tìm kiếm cục bộ.
5. **15 bộ dữ liệu có độc lập không?** Không, chỉ có 5 đơn vị độc lập. Vì vậy mới có phần kiểm chứng trên 11 khu vực không chung điểm nào.
6. **Có chọn kết quả đẹp để báo cáo không?** Giả thuyết, cách chọn khu vực và kiểm định được chốt trước khi chạy; ba trong bảy giả thuyết không được ủng hộ và đều được ghi.
7. **Dữ liệu phần lớn là giả định thì kết luận còn đúng không?** Tính trung bình, GA vẫn hơn cả hai loại Greedy trong toàn bộ 15 tình huống thay đổi giả định và trọng số. Còn độ chính xác của từng lịch trình ngoài thực tế thì chưa được đánh giá.
8. **Ai kiểm tra chương trình?** Bộ kiểm tra ràng buộc viết riêng trong Java, và một chương trình Python độc lập tính lại 2750 lịch trình. Chương trình này cũng được thử với lịch trình cố ý làm sai để chắc chắn nó phát hiện được lỗi.
9. **GA có cho nghiệm tối ưu không?** Không bảo đảm. GA gần như tối ưu ở bộ 8 điểm, nhưng ở khu vực lớn nhất kém nghiệm tốt nhất từng biết 8,1%.

# Chạy lại

```bash
mvn -o -B -pl ai-agent-eval -am package dependency:build-classpath -DskipTests -Dmdep.outputFile=target/eval-classpath.txt -DincludeScope=runtime
CP=ai-agent-eval/target/classes:$(cat ai-agent-eval/target/eval-classpath.txt)
java -cp "$CP" com.example.aiagent.itinerary.ItineraryExperiment compare ai-agent-eval/itinerary/instances <tệp CSV mới> 4   # comparison.csv
java -cp "$CP" com.example.aiagent.itinerary.ItineraryExperiment scored ai-agent-eval/itinerary/instances <tệp CSV mới> 4    # scored-greedy.csv
java -cp "$CP" com.example.aiagent.itinerary.ItineraryExperiment equal ai-agent-eval/itinerary/instances <tệp CSV mới> 4     # equal-value.csv

# Phần kiểm chứng: confirmation.csv, sensitivity.csv
java -cp "$CP" com.example.aiagent.itinerary.ConfirmationExperiment confirm <tệp CSV mới> 4 ai-agent-eval/itinerary/confirmation-instances
java -cp "$CP" com.example.aiagent.itinerary.ConfirmationExperiment sensitivity <tệp CSV mới> 4 ai-agent-eval/itinerary/confirmation-instances ai-agent-eval/itinerary/instances

# Phần GA lai: hybrid-grid.csv (khoảng 10 phút với 10 luồng), hybrid-evaluation.csv
java -cp "$CP" com.example.aiagent.itinerary.HybridExperiment grid <tệp CSV mới> 10 ai-agent-eval/itinerary/instances
java -cp "$CP" com.example.aiagent.itinerary.HybridExperiment evaluate <tệp CSV mới> 10 ai-agent-eval/itinerary/confirmation-instances HYBRID_20_5_200 NO_CROSSOVER_100_5_200

python3 ai-agent-eval/itinerary/verify.py
python3 ai-agent-eval/itinerary/report.py
```

`tune` và `weights` thay cho `compare` tạo lại hai bảng chọn tham số. `report.py --check` báo lỗi nếu báo cáo không khớp CSV.
