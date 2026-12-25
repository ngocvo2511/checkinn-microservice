# So sánh Genetic Algorithm và Greedy cho bài toán lập lịch trình

> Tệp này được sinh từ `ai-agent-eval/itinerary/report.template.md` và các tệp CSV trong `results/`. Không sửa trực tiếp.

## Kết luận

- **So với Greedy của đề cương** (luôn đến điểm gần nhất), GA có nghiệm Greedy đạt giá trị mục tiêu cao hơn trung bình **{{gain_mean}}%** (thấp nhất {{gain_min}}%, cao nhất {{gain_max}}%) trên {{instances}} bộ dữ liệu; {{gain_none}} bộ không cải thiện. Phần tăng đến chủ yếu từ việc chọn điểm nổi bật và hợp sở thích hơn: GA di chuyển ít hơn ở {{travel_less}} bộ nhưng nhiều hơn ở {{travel_more}} bộ (p = {{travel_p}}).
- **So với Greedy có tính điểm**, một đối thủ cũng nhìn độ nổi bật và sở thích, GA vẫn cao hơn ở mọi bộ nhưng mức tăng chỉ còn trung bình **{{scored_mean}}%** (từ {{scored_min}}% đến {{scored_max}}%). Lần này GA hơn nhờ đi ít hơn: thời gian di chuyển thấp hơn trung bình {{scored_travel}}%, đổi lại điểm tham quan quy đổi thấp hơn một chút.
- **Khi mọi điểm có giá trị như nhau và không giới hạn số điểm mỗi ngày**, tức chỉ xét các tiêu chí của đề cương, GA giảm thời gian di chuyển trung bình **{{equal_travel_mean}}%** so với Greedy (p = {{equal_travel_p}}), tính trên mỗi điểm là {{equal_per_sight}}% ({{equal_per_sight_p}}). Số điểm tham quan nhiều hơn ở {{equal_more}} bộ, nhưng khác biệt chung không có ý nghĩa thống kê (p = {{equal_visited_p}}).
- Vì vậy chỉ nên nói GA giảm thời gian di chuyển khi nêu rõ cấu hình. Với cấu hình dịch vụ đang dùng, GA không giảm thời gian di chuyển so với Greedy của đề cương.
- Mọi lịch trình đều hợp lệ (số lần vi phạm: {{invalid}} trên {{runs}} lần chạy).
- Trên {{exact_instances}} bộ nhỏ có thể liệt kê hết, với cấu hình của dịch vụ, khoảng cách trung bình tới nghiệm tốt nhất là {{gap_seeded}}% với GA có nghiệm Greedy, {{gap_random}}% với GA khởi tạo ngẫu nhiên, {{gap_scored}}% với Greedy có tính điểm và {{gap_greedy}}% với Greedy.

![Mức tăng giá trị mục tiêu](gain.svg)

## Cách đo

- **Dữ liệu:** địa điểm và giờ mở cửa từ place-service, ma trận thời gian từ OSRM, xuất ngày 23/12/2026 và đóng băng trong `ai-agent-eval/itinerary/instances` cùng `SHA256SUMS`. Tệp sai checksum làm chương trình dừng. Khi chạy không cần mạng hay cơ sở dữ liệu.
- **Bộ so sánh:** Hà Nội, Đà Nẵng, Huế, Hồ Chí Minh, Đà Lạt; mỗi nơi xin 10 điểm/1 ngày, 20 điểm/3 ngày, 40 điểm/5 ngày trong bán kính 20 km. Nơi không đủ điểm dùng số thật ghi trong bảng (Đà Nẵng 23, Đà Lạt 25).
- **Yêu cầu chung:** từ thứ Hai 11/01/2027, 08:00–21:00, nhịp vừa phải (tối đa 4 điểm/ngày), có bữa trưa và tối, sở thích di tích và thiên nhiên.
- **Bốn phương pháp:** *Greedy* là đối chứng của đề cương, luôn đến điểm khả thi gần nhất. *Greedy có tính điểm* chọn điểm khả thi có (điểm tham quan quy đổi − phút di chuyển − phút chờ) cao nhất, tính cả đường vòng ghé ăn nếu bữa ăn đến trước điểm đó. GA chạy hai kiểu: khởi tạo ngẫu nhiên và có nghiệm Greedy trong quần thể đầu, đúng như dịch vụ. Greedy có tính điểm không được đưa vào quần thể đầu.
- **Hai cấu hình:** *cấu hình của dịch vụ* dùng hàm mục tiêu dưới đây và tối đa 4 điểm/ngày. *Cấu hình giá trị như nhau* cho mỗi điểm đúng 30, bỏ phần nổi bật và sở thích, và bỏ giới hạn số điểm/ngày; giờ mở cửa và giờ kết thúc ngày vẫn giữ. Ở cấu hình đầu mọi phương pháp đều chạm trần 4 điểm/ngày nên số điểm không thể khác nhau.
- **Thứ tự thực hiện:** Greedy có tính điểm và cấu hình giá trị như nhau được thêm ngày 25/12/2026, sau khi đã biết kết quả so sánh đầu tiên, nhằm trả lời hai hạn chế của nó. Cách tính được chốt trước khi chạy và tham số GA không chỉnh lại.
- **Công bằng:** các phương pháp dùng chung ứng viên, ma trận, quy tắc bữa ăn và bộ giải mã. Tính hợp lệ do một bộ kiểm tra viết riêng xác nhận.
- **Hàm mục tiêu:** mỗi điểm tham quan được 30 + 5 × độ nổi bật + 20 nếu hợp sở thích ("điểm tham quan quy đổi"), trừ 1 cho mỗi phút di chuyển và mỗi phút chờ.
- **Lặp lại:** GA chạy 30 hạt giống (1–30) mỗi bộ. Hai loại Greedy là tất định, lặp 30 lần chỉ để đo thời gian. Giới hạn 2 giây của dịch vụ được tắt để kết quả tái lập được; số lần bị cắt vì thời gian: {{limited}}. Hai lần chạy toàn bộ cho cùng mọi cột trừ thời gian.
- **Kiểm định:** Wilcoxon dấu-hạng, hai phía, tính chính xác, ghép cặp theo trung bình của từng bộ dữ liệu.
- **Máy đo:** Intel Core i5-1340P, 16 GB RAM, OpenJDK 21, 4 luồng song song, máy đang chạy các chương trình khác. Thời gian chỉ để tham khảo; số đo trong container ghi ở README của ai-agent-service.

## Chọn tham số

Chỉ dùng Ninh Bình và Nha Trang, không trùng bộ so sánh, và chốt trước khi chạy so sánh.

Trọng số thời gian là lựa chọn thiết kế chứ không phải kết quả tối ưu: đổi trọng số là đổi chính thước đo. Mức 1,00 được chọn vì giảm thời gian di chuyển mà không mất điểm tham quan; mức 2,00 gần như không giảm thêm.

{{weights}}

Lưới tham số GA, 10 hạt giống mỗi cấu hình. Cấu hình in đậm được chọn: khoảng cách {{chosen_gap}}% so với {{best_gap}}% của cấu hình tốt nhất, trong khi cấu hình tốt nhất chạy lâu gấp {{time_ratio}} lần.

{{tuning}}

## Kết quả với cấu hình của dịch vụ

Trung bình ± độ lệch chuẩn; không ghi độ lệch khi mọi lần chạy bằng nhau. Lần chạy GA lâu nhất trong mọi cấu hình mất {{slowest}} ms.

{{quality}}

![Phút di chuyển trên mỗi điểm](travel.svg)

Greedy phải chờ ở: {{greedy_wait}}. GA không có thời gian chờ ở bộ nào.

Greedy có tính điểm đạt mục tiêu cao hơn Greedy (p = {{scored_p}}) nhưng thấp hơn ở {{scored_worse}} bộ: nó chạy theo điểm có giá trị cao nên đi xa hơn ở mọi bộ.

### Kiểm định

{{tests}}

### So với nghiệm tốt nhất

Nghiệm tốt nhất tìm bằng cách thử mọi thứ tự của tối đa 8 điểm qua cùng bộ giải mã, nên là tối ưu trong không gian mà mọi phương pháp ở đây tìm kiếm, không phải trên mọi lịch trình có thể nghĩ ra. "Số lần đạt" là tỉ lệ lần chạy bằng nghiệm này.

{{exact}}

## Kết quả khi mọi điểm có giá trị như nhau

Mục tiêu ở đây là 30 × số điểm − phút di chuyển − phút chờ, nên không so được với mục tiêu ở phần trên.

{{equal_quality}}

![Phút di chuyển trên mỗi điểm khi mọi điểm có giá trị như nhau](travel-equal.svg)

- GA có nghiệm Greedy di chuyển ít hơn Greedy ở {{equal_travel_less}} bộ. Ba bộ di chuyển nhiều hơn ({{equal_travel_more}}) đều là bộ mà GA xếp được nhiều điểm hơn.
- Số điểm: GA nhiều hơn ở {{equal_more}} bộ, bằng ở {{equal_same}} bộ và ít hơn ở {{equal_fewer}}. Ở bộ đó GA xếp ít hơn trung bình {{equal_fewer_sights}} điểm nhưng bớt được {{equal_fewer_travel}} phút di chuyển, đúng với mức 30 cho mỗi điểm.
- GA khởi tạo ngẫu nhiên thua Greedy ở {{equal_random_lost}}. Với bài toán lớn hơn, tham số đã chọn chưa đủ để tìm từ đầu, nên việc đưa nghiệm Greedy vào quần thể đầu có tác dụng rõ; ở cấu hình của dịch vụ thì không thấy khác biệt.

### Kiểm định

{{equal_tests}}

### So với nghiệm tốt nhất

Cột "kém tối ưu" tính bằng đơn vị mục tiêu, không phải phần trăm, vì có bộ mà nghiệm tối ưu âm. Trung bình Greedy kém {{equal_gap_greedy}}, GA có nghiệm Greedy kém {{equal_gap_seeded}}.

{{equal_exact}}

## Hạn chế

- Greedy có tính điểm chỉ là một cách làm baseline mạnh hơn; tìm kiếm cục bộ hoặc bộ giải chính xác có thể mạnh hơn nữa và chưa được thử.
- Mức 30 cho mỗi điểm ở cấu hình giá trị như nhau là mức nền có sẵn của hàm mục tiêu, không phải số đo từ người dùng. Mức khác sẽ đổi cách đánh đổi giữa số điểm và thời gian di chuyển.
- Các giá trị p không hiệu chỉnh cho việc kiểm định nhiều lần, nên các giá trị p sát 0,05 chỉ là gợi ý.
- Phần lớn giờ mở cửa và toàn bộ thời lượng tham quan là giả định theo loại địa điểm. Dữ liệu được đóng băng trước khi 9 nơi được rà soát lại theo trang chính thức, nên kết quả không phản ánh lần rà soát đó.
- Thời gian di chuyển giả định đi ô tô, không theo giờ cao điểm. Một cặp điểm ở bộ Hà Nội 40 điểm không có tuyến đường và dùng ước tính.
- {{instances}} bộ dữ liệu từ 5 thành phố, trong đó các bộ cùng thành phố có điểm trùng nhau nên không hoàn toàn độc lập; giá trị p cần đọc thận trọng.
- Chỉ thử một nhịp độ, một cặp sở thích và một ngày bắt đầu.

## Chạy lại

```bash
mvn -o -B -pl ai-agent-eval -am package dependency:build-classpath -DskipTests -Dmdep.outputFile=target/eval-classpath.txt -DincludeScope=runtime
CP=ai-agent-eval/target/classes:$(cat ai-agent-eval/target/eval-classpath.txt)
java -cp "$CP" com.example.aiagent.itinerary.ItineraryExperiment compare ai-agent-eval/itinerary/instances <tệp CSV mới> 4   # comparison.csv
java -cp "$CP" com.example.aiagent.itinerary.ItineraryExperiment scored ai-agent-eval/itinerary/instances <tệp CSV mới> 4    # scored-greedy.csv
java -cp "$CP" com.example.aiagent.itinerary.ItineraryExperiment equal ai-agent-eval/itinerary/instances <tệp CSV mới> 4     # equal-value.csv
python3 ai-agent-eval/itinerary/report.py
```

`tune` và `weights` thay cho `compare` tạo lại hai bảng chọn tham số. `report.py --check` báo lỗi nếu báo cáo không khớp CSV.
