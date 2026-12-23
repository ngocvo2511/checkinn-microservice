# So sánh Genetic Algorithm và Greedy cho bài toán lập lịch trình

> Tệp này được sinh từ `ai-agent-eval/itinerary/report.template.md` và các tệp CSV trong `results/`. Không sửa trực tiếp.

## Kết luận

- GA có nghiệm Greedy đạt giá trị mục tiêu cao hơn Greedy trung bình **{{gain_mean}}%** (thấp nhất {{gain_min}}%, cao nhất {{gain_max}}%) trên {{instances}} bộ dữ liệu; {{gain_none}} bộ không cải thiện.
- Phần tăng đến chủ yếu từ việc **chọn điểm nổi bật và hợp sở thích hơn**, không phải từ việc đi ít hơn: so với Greedy, GA di chuyển ít hơn ở {{travel_less}} bộ nhưng nhiều hơn ở {{travel_more}} bộ. Không nên phát biểu rằng GA luôn giảm thời gian di chuyển.
- Cả ba phương pháp xếp số điểm tham quan như nhau và mọi lịch trình đều hợp lệ (số lần vi phạm: {{invalid}} trên {{runs}} lần chạy).
- Trên {{exact_instances}} bộ nhỏ có thể liệt kê hết, khoảng cách trung bình tới nghiệm tốt nhất là {{gap_seeded}}% với GA có nghiệm Greedy, {{gap_random}}% với GA khởi tạo ngẫu nhiên và {{gap_greedy}}% với Greedy.

![Mức tăng giá trị mục tiêu](gain.svg)

## Cách đo

- **Dữ liệu:** địa điểm và giờ mở cửa từ place-service, ma trận thời gian từ OSRM, xuất ngày 23/12/2026 và đóng băng trong `ai-agent-eval/itinerary/instances` cùng `SHA256SUMS`. Tệp sai checksum làm chương trình dừng. Khi chạy không cần mạng hay cơ sở dữ liệu.
- **Bộ so sánh:** Hà Nội, Đà Nẵng, Huế, Hồ Chí Minh, Đà Lạt; mỗi nơi xin 10 điểm/1 ngày, 20 điểm/3 ngày, 40 điểm/5 ngày trong bán kính 20 km. Nơi không đủ điểm dùng số thật ghi trong bảng (Đà Nẵng 23, Đà Lạt 25).
- **Yêu cầu chung:** từ thứ Hai 11/01/2027, 08:00–21:00, nhịp vừa phải (tối đa 4 điểm/ngày), có bữa trưa và tối, sở thích di tích và thiên nhiên.
- **Công bằng:** các phương pháp dùng chung ứng viên, ma trận, quy tắc bữa ăn và bộ giải mã. Tính hợp lệ do một bộ kiểm tra viết riêng xác nhận.
- **Hàm mục tiêu:** mỗi điểm tham quan được 30 + 5 × độ nổi bật + 20 nếu hợp sở thích ("điểm tham quan quy đổi"), trừ 1 cho mỗi phút di chuyển và mỗi phút chờ.
- **Lặp lại:** GA chạy 30 hạt giống (1–30) mỗi bộ. Greedy là tất định, lặp 30 lần chỉ để đo thời gian. Giới hạn 2 giây của dịch vụ được tắt để kết quả tái lập được; số lần bị cắt vì thời gian: {{limited}}. Hai lần chạy toàn bộ cho cùng mọi cột trừ thời gian.
- **Kiểm định:** Wilcoxon dấu-hạng, hai phía, tính chính xác, ghép cặp theo trung bình của từng bộ dữ liệu.
- **Máy đo:** Intel Core i5-1340P, 16 GB RAM, OpenJDK 21, 4 luồng song song, máy đang chạy các chương trình khác. Thời gian chỉ để tham khảo; số đo trong container ghi ở README của ai-agent-service.

## Chọn tham số

Chỉ dùng Ninh Bình và Nha Trang, không trùng bộ so sánh, và chốt trước khi chạy so sánh.

Trọng số thời gian là lựa chọn thiết kế chứ không phải kết quả tối ưu: đổi trọng số là đổi chính thước đo. Mức 1,00 được chọn vì giảm thời gian di chuyển mà không mất điểm tham quan; mức 2,00 gần như không giảm thêm.

{{weights}}

Lưới tham số GA, 10 hạt giống mỗi cấu hình. Cấu hình in đậm được chọn: khoảng cách {{chosen_gap}}% so với {{best_gap}}% của cấu hình tốt nhất, trong khi cấu hình tốt nhất chạy lâu gấp {{time_ratio}} lần.

{{tuning}}

## Kết quả so sánh

Trung bình ± độ lệch chuẩn; không ghi độ lệch khi mọi lần chạy bằng nhau. Lần chạy GA lâu nhất mất {{slowest}} ms.

{{quality}}

![Phút di chuyển trên mỗi điểm](travel.svg)

Greedy phải chờ ở: {{greedy_wait}}. GA không có thời gian chờ ở bộ nào.

### Kiểm định

{{tests}}

### So với nghiệm tốt nhất

Nghiệm tốt nhất tìm bằng cách thử mọi thứ tự của tối đa 8 điểm qua cùng bộ giải mã, nên là tối ưu trong không gian mà cả hai phương pháp tìm kiếm, không phải trên mọi lịch trình có thể nghĩ ra. "Số lần đạt" là tỉ lệ lần chạy bằng nghiệm này.

{{exact}}

## Hạn chế

- Greedy là baseline gần nhất trước: nó chỉ nhìn khoảng cách, không nhìn độ nổi bật hay sở thích. Một phần lợi thế của GA đến từ đó; một Greedy có tính điểm sẽ là đối thủ mạnh hơn.
- Phần lớn giờ mở cửa và toàn bộ thời lượng tham quan là giả định theo loại địa điểm. Dữ liệu được đóng băng trước khi 9 nơi được rà soát lại theo trang chính thức, nên kết quả không phản ánh lần rà soát đó.
- Thời gian di chuyển giả định đi ô tô, không theo giờ cao điểm. Một cặp điểm ở bộ Hà Nội 40 điểm không có tuyến đường và dùng ước tính.
- {{instances}} bộ dữ liệu từ 5 thành phố, trong đó các bộ cùng thành phố có điểm trùng nhau nên không hoàn toàn độc lập; giá trị p cần đọc thận trọng.
- Chỉ thử một nhịp độ, một cặp sở thích và một ngày bắt đầu.

## Chạy lại

```bash
mvn -o -B -pl ai-agent-eval -am package dependency:build-classpath -DskipTests -Dmdep.outputFile=target/eval-classpath.txt -DincludeScope=runtime
CP=ai-agent-eval/target/classes:$(cat ai-agent-eval/target/eval-classpath.txt)
java -cp "$CP" com.example.aiagent.itinerary.ItineraryExperiment compare ai-agent-eval/itinerary/instances <tệp CSV mới> 4
python3 ai-agent-eval/itinerary/report.py
```

`tune` và `weights` thay cho `compare` tạo lại hai bảng chọn tham số. `report.py --check` báo lỗi nếu báo cáo không khớp CSV.
