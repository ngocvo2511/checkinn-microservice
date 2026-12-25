# So sánh Genetic Algorithm và Greedy cho bài toán lập lịch trình

> Tệp này được sinh từ `ai-agent-eval/itinerary/report.template.md` và các tệp CSV trong `results/`. Không sửa trực tiếp.

## Kết luận

Báo cáo gồm ba phần có sức nặng khác nhau. **Phần thăm dò** ({{instances}} bộ, 5 thành phố) dùng để phát hiện và đặt giả thuyết. **Phần kiểm chứng** ({{areas}} khu vực chưa từng dùng, không chung điểm tham quan nào) kiểm định bảy giả thuyết chốt trước trong [đề cương](CONFIRMATION_PROTOCOL.md). **Phần GA lai** thử một hướng cải tiến sau khi đã thấy kết quả kiểm chứng, nên cũng là thăm dò. Chỉ nên khẳng định những gì phần kiểm chứng ủng hộ.

**Được ủng hộ** (p sau hiệu chỉnh Holm):

- GA tốt hơn Greedy của đề cương về giá trị mục tiêu: trung bình {{h1_percent}}%, {{h1_p}}. Kết quả này dùng GA khởi tạo ngẫu nhiên, nên không phải do GA được cho sẵn nghiệm Greedy.
- GA tốt hơn Greedy có tính điểm: trung bình {{h2_percent}}%, {{h2_p}}. Lợi thế của GA không chỉ do đối chứng ban đầu yếu.
- Khi mọi điểm có giá trị như nhau, GA giảm thời gian di chuyển trên mỗi điểm so với Greedy: trung bình {{h3_percent}}%, {{h3_p}}.
- GA tốt hơn tìm ngẫu nhiên với cùng số lần thử, {{h5_p}}: tiến hóa có tác dụng thật.

**Không được ủng hộ:**

- GA **không** giúp đi được nhiều điểm hơn Greedy ({{h4_p}}).
- GA **không** tốt hơn tìm kiếm cục bộ đơn giản với cùng số lần thử ({{h6_p}} và {{h7_p}}). Xu hướng còn nghiêng về tìm kiếm cục bộ, rõ nhất ở khu vực lớn: tại {{large_area}}, GA kém nghiệm tốt nhất từng biết {{large_ga}}%, tìm kiếm cục bộ kém {{large_local}}%.

**Hướng cải tiến đã thử (thăm dò):** thêm tìm kiếm cục bộ vào GA cho kết quả tốt hơn GA hiện tại ({{hybrid_ga_p}} trở xuống ở cả hai cấu hình, sau hiệu chỉnh) với thời gian chạy tương đương, nhưng chưa cho thấy tốt hơn tìm kiếm cục bộ. Xem [Phần 3](#phần-3-thử-thêm-tìm-kiếm-cục-bộ-vào-ga).

**Không nên viết:** "GA cho lịch trình tối ưu", "GA tăng số điểm tham quan", "GA là thuật toán tốt nhất cho bài toán này", hoặc "GA giảm thời gian di chuyển" mà không nêu cấu hình.

Mọi lịch trình đều hợp lệ. Riêng {{verified}} lịch trình của phần kiểm chứng được một chương trình thứ hai, viết bằng Python và không chung mã, kiểm tra và tính lại điểm từ dữ liệu gốc.

![Kém nghiệm tốt nhất từng biết bao nhiêu](confirmation.svg)

## Chất lượng dữ liệu

{{data_quality}}

- **Nguồn:** địa điểm, giờ mở cửa và độ nổi bật từ place-service; thời gian di chuyển từ OSRM trên bản đồ OpenStreetMap Việt Nam. Mọi bộ được đóng băng kèm SHA-256.
- **Giờ mở cửa phần lớn là giả định:** chỉ {{recorded_old}} điểm ở bộ đầu và {{recorded_new}} điểm ở bộ kiểm chứng có giờ ghi nhận; còn lại dùng giờ mặc định theo loại. Toàn bộ thời lượng tham quan cũng là giá trị mặc định theo loại.
- **Ảnh hưởng tới kết luận:** mọi phương pháp dùng chung dữ liệu nên phép so sánh vẫn công bằng, nhưng lịch trình cụ thể có thể sai so với thực tế. Phần độ nhạy đổi thời lượng ±25%, thu hẹp giờ giả định và tăng thời gian di chuyển để xem kết luận có đổi không.
- **Hai nhóm khác nhau:** khu vực kiểm chứng ít điểm hơn và các điểm cách xa nhau hơn, vì bán kính là 30 km thay vì 20 km. Đây là phép thử ở điều kiện khác, không phải lặp lại y hệt.

# Phần 1: Kiểm chứng độc lập

Đề cương (SHA-256 bắt đầu bằng `{{protocol_sha}}`) được viết trước khi xuất dữ liệu. Nếu tệp bị sửa, chương trình sinh báo cáo sẽ dừng. Không có thay đổi nào so với đề cương và không khu vực nào bị loại.

## Bảy giả thuyết

{{confirm_tests}}

Đơn vị phân tích là khu vực (n = {{areas}}). Khoảng tin cậy là bootstrap theo khu vực, chưa hiệu chỉnh nhiều lần kiểm định. Tương quan hạng bằng 1 hoặc −1 nghĩa là mọi khu vực có khác biệt đều nghiêng về một phía. "Không khác biệt" không có nghĩa là đã chứng minh hai phương pháp ngang nhau.

## GA so với tìm kiếm cục bộ

{{confirm_gaps}}

- Ở cấu hình của dịch vụ, GA hơn ở {{local_higher}} khu vực, kém ở {{local_lower}} và bằng ở {{local_same}}. Phần lớn khu vực nhỏ đến mức cả hai cùng tới nghiệm tốt nhất, nên khác biệt chỉ lộ ra ở khu vực lớn, và ở hai khu vực lớn nhất tìm kiếm cục bộ tốt hơn trong cả hai cấu hình.
- Ở cấu hình giá trị như nhau, tại {{large_area}}, GA kém nghiệm tốt nhất từng biết {{large_ga_equal}}%, tìm kiếm cục bộ kém {{large_local_equal}}%.
- "Tốt nhất từng biết" lấy từ mọi lần chạy, kể cả ba lần tìm kiếm cục bộ dài 300.000 lần thử. Nghiệm tối ưu thật có thể còn tốt hơn.
- **Cập nhật sau kiểm chứng:** các lần chạy ở Phần 3 tìm được nghiệm tốt hơn cho {{hybrid_improved}} trường hợp của cấu hình giá trị như nhau, nên cột "Tốt nhất từng biết" và các khoảng cách ở cấu hình đó đã tính theo nghiệm mới. Bảy kiểm định không dùng cột này nên không đổi.

## Độ nhạy

Mỗi dòng đổi đúng một yếu tố, chạy trên {{sensitivity_units}} khu vực độc lập ({{areas}} khu vực mới và 5 thành phố cũ, bộ 20 điểm/3 ngày), 10 hạt giống. Mỗi ô ghi chênh lệch mục tiêu trung bình và (số khu vực GA hơn/kém). Tổng cộng {{sensitivity_runs}} lần chạy, không lần nào vi phạm ràng buộc. Phần này là mô tả, không kiểm định.

{{sensitivity}}

- Trong cả {{scenarios}} tình huống, GA hơn Greedy ở ít nhất {{sensitivity_wins}} trên {{sensitivity_units}} khu vực và không kém ở khu vực nào; so với Greedy có tính điểm, GA kém nhiều nhất ở {{scored_losses}} khu vực. Kết luận không phụ thuộc vào một lựa chọn giả định hay trọng số cụ thể trong các mức đã thử.
- Tìm kiếm cục bộ cũng hơn GA ở nhiều khu vực hơn trong cả {{scenarios}} tình huống, nên nhận xét ở trên không phải ngẫu nhiên của một cấu hình.
- Thời gian di chuyển lúc tăng lúc giảm tùy tình huống, đúng với cảnh báo không nói chung chung rằng GA giảm di chuyển.

# Phần 2: Thăm dò trên 5 thành phố

- **So với Greedy của đề cương**, GA có nghiệm Greedy cao hơn trung bình **{{gain_mean}}%** (từ {{gain_min}}% đến {{gain_max}}%); {{gain_none}} bộ không cải thiện. GA di chuyển ít hơn ở {{travel_less}} bộ nhưng nhiều hơn ở {{travel_more}} bộ (p = {{travel_p}}).
- **So với Greedy có tính điểm**, GA cao hơn trung bình **{{scored_mean}}%** (từ {{scored_min}}% đến {{scored_max}}%) và di chuyển ít hơn {{scored_travel}}%.
- **Khi mọi điểm có giá trị như nhau**, GA giảm di chuyển trung bình **{{equal_travel_mean}}%** (p = {{equal_travel_p}}), tính trên mỗi điểm là {{equal_per_sight}}% ({{equal_per_sight_p}}). Số điểm nhiều hơn ở {{equal_more}} bộ, không có ý nghĩa thống kê (p = {{equal_visited_p}}).
- Trên {{exact_instances}} bộ nhỏ có thể liệt kê hết, khoảng cách trung bình tới nghiệm tốt nhất là {{gap_seeded}}% với GA có nghiệm Greedy, {{gap_random}}% với GA khởi tạo ngẫu nhiên, {{gap_scored}}% với Greedy có tính điểm và {{gap_greedy}}% với Greedy. Con số này chỉ đúng cho bộ 8 điểm; ở khu vực lớn GA còn cách nghiệm tốt nhất khá xa.

**Các giá trị p trong phần này không phải bằng chứng độc lập.** Bộ 10 điểm nằm trọn trong bộ 20, bộ 20 nằm trọn trong bộ 40. Gộp theo thành phố thì chỉ còn 5 đơn vị, và p nhỏ nhất có thể đạt là 0,0625:

{{city_tests}}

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
- **Lặp lại:** GA chạy 30 hạt giống (1–30) mỗi bộ. Hai loại Greedy là tất định, lặp 30 lần chỉ để đo thời gian. Giới hạn 2 giây của dịch vụ được tắt để kết quả tái lập được; số lần bị cắt vì thời gian: {{limited}}. Tổng số lần chạy của phần này là {{runs}}, số lần vi phạm ràng buộc là {{invalid}}. Hai lần chạy toàn bộ cho cùng mọi cột trừ thời gian.
- **Kiểm định:** Wilcoxon dấu-hạng, hai phía, tính chính xác, ghép cặp theo trung bình của từng bộ dữ liệu (Phần 1: từng khu vực).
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
- GA khởi tạo ngẫu nhiên thua Greedy ở {{equal_random_lost}}. Với bài toán lớn hơn, tham số đã chọn chưa đủ để tìm từ đầu, nên việc đưa nghiệm Greedy vào quần thể đầu có ích ở đây; ở cấu hình của dịch vụ thì không thấy khác biệt.

### Kiểm định

{{equal_tests}}

### So với nghiệm tốt nhất

Cột "kém tối ưu" tính bằng đơn vị mục tiêu, không phải phần trăm, vì có bộ mà nghiệm tối ưu âm. Trung bình Greedy kém {{equal_gap_greedy}}, GA có nghiệm Greedy kém {{equal_gap_seeded}}.

{{equal_exact}}

# Phần 3: Thử thêm tìm kiếm cục bộ vào GA

Phần kiểm chứng cho thấy GA không hơn tìm kiếm cục bộ, nên nhóm thử kết hợp hai cách (memetic algorithm). Thử nghiệm được thiết kế **sau** khi đã thấy kết quả của các khu vực này. Vì vậy đây là thăm dò, và không đủ để khẳng định GA lai tốt hơn trên khu vực mới.

## Cách làm

- **GA lai:** sau mỗi thế hệ, các cá thể tốt nhất có giá trị mục tiêu khác nhau được cải thiện bằng tìm kiếm cục bộ, với đúng ba phép đột biến của GA.
- **Đối chứng bỏ lai ghép:** giống GA lai nhưng cá thể con chỉ là bản sao đã đột biến. Đối chứng này cho biết phép lai ghép đóng góp gì.
- **Cùng ngân sách:** với mỗi khu vực và hạt giống, mọi phương pháp được giải mã đúng số thứ tự mà GA hiện tại đã dùng.
- **Chọn tham số:** {{hybrid_grid}} cấu hình cho mỗi biến thể, 10 hạt giống, trên các bộ 20 và 40 điểm của {{hybrid_first}} thành phố cũ. Khi chấm một thành phố cũ, tham số chỉ được chọn từ các thành phố còn lại. Lần nào GA lai cũng chọn cùng một cấu hình: quần thể {{hybrid_population}}, cải thiện {{hybrid_refined}} cá thể, mỗi cá thể {{hybrid_steps}} bước.
- **Chấm điểm:** {{hybrid_areas}} khu vực, gồm {{hybrid_first}} thành phố cũ (10 hạt giống) và {{areas}} khu vực kiểm chứng (30 hạt giống). Đơn vị phân tích là khu vực. Mọi lịch trình đều hợp lệ; {{hybrid_verified}} lịch trình ở {{areas}} khu vực kiểm chứng còn được chương trình Python tính lại.

## Kết quả

{{hybrid_tests}}

"Hơn", "Kém" và "Bằng" là số khu vực. p Holm hiệu chỉnh cho sáu phép so sánh trong bảng.

- **So với GA hiện tại:** GA lai tốt hơn ở cả hai cấu hình và không kém ở khu vực nào. Trên {{areas}} khu vực kiểm chứng, thời gian chạy trung bình là {{hybrid_millis}} ms so với {{hybrid_ga_millis}} ms.
- **So với tìm kiếm cục bộ:** chưa thấy khác biệt ở cấu hình của dịch vụ ({{hybrid_local_p}}). Ở cấu hình giá trị như nhau, khác biệt chỉ có ý nghĩa khi chưa hiệu chỉnh ({{hybrid_local_equal_raw}}, sau hiệu chỉnh {{hybrid_local_equal_p}}).
- **Vai trò của lai ghép:** bỏ lai ghép không làm kết quả kém đi một cách rõ rệt. Vì vậy chưa có bằng chứng rằng phần cải thiện đến từ lai ghép, là phép đặc trưng của GA.
- **Khi tăng ngân sách** lên {{hybrid_full_budget}} lần thử cho mọi phương pháp trên {{areas}} khu vực kiểm chứng, GA lai hơn/kém/bằng tìm kiếm cục bộ ở {{hybrid_full_service}} khu vực với cấu hình của dịch vụ và {{hybrid_full_equal}} với cấu hình giá trị như nhau.

## Các bộ lớn nhất

Khoảng cách trung bình tới nghiệm tốt nhất từng biết, ở {{hybrid_large_count}} bộ có từ {{hybrid_large_from}} điểm:

{{hybrid_large}}

- Ở cả {{hybrid_large_count}} bộ này, GA lai tốt hơn GA hiện tại nhưng kém tìm kiếm cục bộ, trong cả hai cấu hình. Ở các bộ nhỏ hơn, tính theo khu vực, GA lai không kém tìm kiếm cục bộ ở nơi nào.
- Mốc {{hybrid_large_from}} điểm được chọn sau khi xem kết quả và chỉ có {{hybrid_large_count}} khu vực, nên đây là một nhận xét để kiểm tra tiếp, không phải kết luận.

**Quyết định:** không thay GA trong dịch vụ, vì GA lai chưa cho thấy tốt hơn tìm kiếm cục bộ. Muốn đi tiếp cần đề cương mới, công bố trước khi chạy, và các khu vực mới có nhiều điểm.

# Hạn chế

- **Quy mô kiểm chứng:** {{areas}} khu vực, trong đó 9 khu vực chỉ có một ngày. Bằng chứng về lịch trình nhiều ngày ở khu vực mới còn ít, và cỡ mẫu này khó phát hiện khác biệt nhỏ.
- **Thứ tự thời gian của đề cương:** đề cương được viết trước khi chạy nhưng không đăng ký ở bên thứ ba. SHA-256 chỉ chứng minh tệp không bị sửa so với bản mà chương trình đang giữ.
- **Dữ liệu giả định:** xem phần Chất lượng dữ liệu. Dữ liệu bộ đầu được đóng băng trước khi 9 nơi được rà soát lại theo trang chính thức.
- **Hàm mục tiêu do nhóm đặt ra:** điểm nổi bật, sở thích và mức 30 mỗi điểm chưa được đối chiếu với đánh giá của người dùng thật. "Tốt hơn" trong báo cáo là tốt hơn theo hàm này.
- **Thời gian di chuyển:** giả định đi ô tô, không theo giờ cao điểm; phần độ nhạy chỉ thử tăng đều 1,5 lần.
- **Đối chứng:** chưa so với bộ giải chính xác hay thuật toán chuyên dụng cho bài toán team orienteering có khung giờ.
- **Tham số GA** được chỉnh trên Ninh Bình và Nha Trang, là các bộ nhỏ, nên có thể chưa phù hợp với bài toán lớn.
- **GA lai (Phần 3)** được thiết kế và chấm trên các khu vực đã biết kết quả của GA và tìm kiếm cục bộ, nên cần dữ liệu mới để xác nhận.
- **Các giá trị p ở Phần 2** không hiệu chỉnh nhiều lần kiểm định và không độc lập.

# Câu hỏi hội đồng có thể đặt ra

1. **Vì sao không dùng Greedy cho đơn giản?** Vì chất lượng thấp hơn rõ rệt trên khu vực mới ({{h1_percent}}%, {{h1_p}}), trong khi GA chỉ mất trung bình {{ga_millis}} ms mỗi lịch trình khi đo trên máy phát triển.
2. **Có phải đối chứng quá yếu?** Greedy gần nhất là đối chứng trong đề cương. Nhóm thêm Greedy có tính điểm, dùng đúng thông tin GA dùng, và GA vẫn hơn {{h2_percent}}% ({{h2_p}}).
3. **GA hơn gì việc thử ngẫu nhiên?** Với cùng số lần thử, GA tốt hơn có ý nghĩa ({{h5_p}}).
4. **Vì sao chọn GA mà không phải tìm kiếm cục bộ?** GA là phương pháp đã đăng ký trong đề cương. Kết quả không cho thấy GA tốt hơn tìm kiếm cục bộ, và ở khu vực lớn còn kém hơn. Nhóm báo cáo điều này và đã thử kết hợp hai cách (Phần 3): GA lai hơn GA hiện tại, nhưng chưa cho thấy hơn tìm kiếm cục bộ.
5. **15 bộ dữ liệu có độc lập không?** Không, chỉ có 5 đơn vị độc lập. Vì vậy mới có phần kiểm chứng trên {{areas}} khu vực không chung điểm nào.
6. **Có chọn kết quả đẹp để báo cáo không?** Giả thuyết, cách chọn khu vực và kiểm định được chốt trước khi chạy; ba trong bảy giả thuyết không được ủng hộ và đều được ghi.
7. **Dữ liệu phần lớn là giả định thì kết luận còn đúng không?** Tính trung bình, GA vẫn hơn cả hai loại Greedy trong toàn bộ {{scenarios}} tình huống thay đổi giả định và trọng số. Còn độ chính xác của từng lịch trình ngoài thực tế thì chưa được đánh giá.
8. **Ai kiểm tra chương trình?** Bộ kiểm tra ràng buộc viết riêng trong Java, và một chương trình Python độc lập tính lại {{verified}} lịch trình. Chương trình này cũng được thử với lịch trình cố ý làm sai để chắc chắn nó phát hiện được lỗi.
9. **GA có cho nghiệm tối ưu không?** Không bảo đảm. GA gần như tối ưu ở bộ 8 điểm, nhưng ở khu vực lớn nhất kém nghiệm tốt nhất từng biết {{large_ga}}%.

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
