# Phase 10 — Số viết bằng chữ bị model bỏ sót hoặc cắt cụt

Ngày 2026-12-24. Nhánh `fix/agent-nlu-dropped-number-words`, tạo từ `origin/master` `8879da34` (gọi là "master"). Làm offline, 0 request
Gemini. Prompt `v4-r11`, schema, contract, định tuyến và danh sách từ không đổi. "Hôm nay" trong các phép đo là 2026-11-20.

## Kết luận ngắn

- **Đã sửa năm lỗi K, L, M, N, O** ở validator, chỉ trên contract v4. Model bỏ sót hoặc cắt cụt một con số viết bằng chữ thì hệ thống hỏi lại.
- **Gate:** K1–K6 đạt; O1–O6 (lỗi O, ngày 2026-12-25, so với `186c1427`) đạt. K5 tính theo cấu hình mặc định của Maven (một tiến trình), xem mục 3 về các lượt nhiều tiến trình.
- **Câu trả lời thật của model chuyển từ nhận sang hỏi lại: 0** cho cả năm lỗi, trên 3.778 lượt `replay` và 4.864 dòng `direct`. Bằng chứng này yếu: chỉ 4 câu
  khác nhau trong dữ liệu đó có số đếm bằng chữ đứng trước bốn danh từ, và ba trong bốn câu là "một phòng"; chỉ 2 câu khác nhau có số tiền viết
  bằng chữ, mỗi câu một giá.
- **Đường nhanh:** 0 khác biệt.
- **Còn lại:** "năm trăm k", "một tr", "một tỷ" và "triệu rưỡi" bị bỏ sót vẫn không bị phát hiện (mục 5, dòng 1), vì nằm ngoài phạm vi lỗi O.

## 1. Trước và sau

Giá trị validator nhận. Mọi câu đứng sau "Tìm khách sạn ở Huế".

| Lỗi | Khách viết | Model báo | Master | Nay |
|---|---|---|---|---|
| K | hai phòng (hai mươi lăm phòng; một, ba, mười hai người lớn; một, hai trẻ em; bốn, năm sao), tối đa 2 triệu/đêm | chỉ giá | **áp giá, bỏ số đếm** | hỏi lại, `UNREPORTED_NUMBER` |
| K | tối đa 800 nghìn hai phòng mỗi đêm | chỉ giá, đoạn trùm cả "hai phòng" | **áp giá, bỏ số phòng** | hỏi lại, như "2 phòng" |
| K | một phòng, tối đa 2 triệu/đêm | chỉ giá | áp giá | giữ nguyên |
| L | tối đa một triệu hai trăm nghìn (ngàn)/đêm | "tối đa một triệu" | **1.000.000** | hỏi lại |
| L | tối đa hai triệu năm trăm nghìn/đêm | "tối đa hai triệu" | **2.000.000** | hỏi lại |
| L | tối đa 1 (một) triệu rưỡi/đêm | "tối đa 1 (một) triệu" | **1.000.000** | hỏi lại |
| L | mười hai phòng; hai mươi phòng | "hai phòng"; "mươi phòng" | **2; 10 phòng** | hỏi lại |
| L | tăng thêm một triệu rưỡi | "tăng thêm một triệu" | **cộng 1.000.000** | hỏi lại |
| M | tối đa hai, ba (hai hoặc ba) triệu/đêm | 3.000.000 | **3.000.000** | hỏi lại |
| M | hai, ba phòng; 2,5 phòng | 3; 5 | **3; 5 phòng** | hỏi lại |
| M | 4,5 sao; 4 hoặc 5 sao | [5] | **5 sao** | hỏi lại |
| N | giá mỗi đêm tối đa 1 triệu năm mới này; … 1 triệu 5 mới | 1.500.000 | **1.500.000** | hỏi lại |
| N | tối đa 1 triệu 5 mỗi đêm; tối đa một triệu năm mỗi đêm; toi da 1 trieu 5 moi dem | 1.500.000 | 1.500.000 | giữ nguyên |
| O | từ một triệu đến hai triệu/đêm | tối thiểu, "từ một triệu" | **tối thiểu 1.000.000, bỏ mức tối đa** | hỏi lại, `UNREPORTED_NUMBER` |
| O | tối thiểu một triệu, tối đa hai triệu/đêm | tối đa, "tối đa hai triệu" | **tối đa 2.000.000, bỏ mức tối thiểu** | hỏi lại, `UNREPORTED_NUMBER` |
| O | từ một triệu đến hai triệu/đêm | cả hai giá | 1.000.000–2.000.000 | giữ nguyên |
| O | đặt cọc năm trăm nghìn được không | câu hỏi, không báo số tiền | trả lời câu hỏi | hỏi lại, như "500 nghìn" |

## 2. Cách sửa

Lớp mới `SentenceNumbers` tách câu thành các con số trọn vẹn, bằng chữ và bằng chữ số, kèm vị trí. Lớp này không dùng regex. Nó đọc dấu trong
câu gốc nên phân biệt được "năm" với "nam", "sáu" với "sau", "tư" với "từ", "hai" với "Hải".

- **K:** số bằng chữ ngay trước "phòng", "người lớn", "trẻ em", "sao" phải nằm trong một đoạn model đã báo. Áp cho cả ba chỗ đang gọi
  `unreportedNumber`. Bỏ riêng "một phòng". `countsOnceRefused`, `millionsWithNganOrK`, `approximateInWords` đã xoá; `spokenTenths` còn vì
  đường nhanh dùng.
- **L:** đoạn không được bắt đầu hay kết thúc giữa một con số của câu. "một triệu hai trăm nghìn" và "một triệu rưỡi" là một con số; "một triệu
  hai phòng" là hai.
- **M:** một số khác đứng ngay trước, chỉ cách bằng dấu phẩy, "hoặc" hay "hay", thì là hai lựa chọn. Không tính khi số trước là đuôi giá ("một
  triệu hai, ba phòng"), nằm trong đoạn model báo là thứ khác (ngày, tên khách sạn), hoặc đứng sau từ được đánh số ("ngày 5", "quận hai").
- **N:** "mỗi" kết thúc giá, "mới" thì không. Khi không dấu, "moi" phải đi với "dem", "phong" hoặc "ngay". Quy tắc này chỉ dùng khi đọc phần lẻ
  sau triệu. Đường nhanh và phép kiểm đuôi giá giữ quy tắc cũ, nên câu "năm mới" cũng không bị áp thành 1.000.000.
- **O:** số tiền có phần viết bằng chữ và đơn vị "triệu", "nghìn" hay "ngàn" phải nằm trọn trong các đoạn model đã báo, kể cả đuôi "hai trăm
  nghìn", "rưỡi", "tư". Đuôi "tư" theo đúng quy tắc kết thúc giá của lỗi N, nên "một triệu hai phòng" vẫn là 1 triệu và 2 phòng. Phép kiểm chạy
  trên câu gốc và đoạn gốc, ở cùng ba chỗ với K. "vài triệu", "mấy triệu", "tiền triệu" không có con số nên không bị kiểm. Câu không dấu: "nam",
  "sau", "bay", "tam" ngay trước đơn vị tiền luôn là số.

**Câu không dấu:** "nam", "sau", "bay", "tam" đứng một mình chỉ được coi là số khi ở đầu mệnh đề, sau một số hay đơn vị tiền, sau "va"/"cho",
hoặc ngay sau một đoạn đã báo ("o hue nam phong"). "nam sao" luôn là năm sao. Các chỗ khác ("mien nam phong dep", "tuan sau phong dep") giữ
kết quả cũ.

**"không trẻ em", "không phòng"** nằm ngoài mọi đoạn vẫn bị hỏi lại khi câu có tiêu chí, đúng như master.

## 3. Gate

| Gate | Kết quả |
|---|---|
| K1 | **Đạt.** Mọi dòng bốn bảng và mọi bẫy, kiểm giá trị cuối trong tiêu chí; ba dạng ở mục 4 bị từ chối giống hệt master |
| K2 | **Đạt.** 0 draft thiếu hoặc cắt cụt được nhận; 0 draft đủ và đúng bị từ chối thêm |
| K3 | **Đạt.** 0 khác biệt trên mọi bộ câu |
| K4 | **Đạt.** `replay`, `direct`: 0 khác biệt. `ValidatorDraftSweep`: 226 trên 400.000 khác, 0 draft mới được nhận |
| K5 | **Đạt ở cấu hình mặc định.** `ai-agent-service` 2.225 test (master 2.154), 49 bỏ qua, 0 lỗi; `ai-agent-eval` 758 test, 8 bỏ qua, 0 lỗi |
| K6 | **Đạt.** 251 vị trí, nhóm C 24; không vị trí nào đổi |

**K5 khi chạy 4 tiến trình** (`ai-agent-service`, 7 lượt trên nhánh này, 6 lượt trên master):

| Test đỏ | Nhánh này | Master |
|---|---:|---:|
| `ItineraryApiTest`, 2 ca (phụ thuộc thứ tự, đã biết) | 2/7 | 3/6 |
| `HybridTurnLifecycleTest.lateProviderCannotCommitAndLeaseCannotBeSuperseded` | 2/7 | 0/6 |
| `AgentApiSessionRevocationTest.rev90_mutationSensitivity` | 1/7 | 0/6 |

Hai dòng cuối chưa rõ nguyên nhân. Ca `HybridTurnLifecycleTest` đỏ khi provider giả không được gọi trong 1 giây, tức là trước khi validator chạy, nên nhiều
khả năng do tranh CPU. Chưa chứng minh được: chạy riêng nó cạnh test mới ba lần đều xanh. Năm lượt cuối không lặp lại hai lỗi này.

**Gate lỗi O**, so với `186c1427`:

| Gate | Kết quả |
|---|---|
| O1 | **Đạt.** Hai dòng của đề và tám bẫy, có dấu và không dấu |
| O2 | **Đạt.** 330.000 draft của câu có hai giá từ 100 nghìn đến 20 triệu (chữ, chữ số, trộn): 0 draft thiếu một giá được nhận, trước đó 42.729; cả 27.436 draft đủ đang được nhận vẫn được nhận. 0 khác biệt giữa bản chữ và bản chữ số |
| O3 | **Đạt.** 0 khác biệt |
| O4 | **Đạt.** `replay`, `direct`, `det`, `dry`: 0 khác biệt. `ValidatorDraftSweep` 400.000 dòng: 1 khác, một câu hỏi nay bị hỏi lại; 0 giá trị mới |
| O5 | **Đạt, một tiến trình.** `ai-agent-service` 2.239 test, 49 bỏ qua, 0 lỗi; `ai-agent-eval` 758 test, 8 bỏ qua, 0 lỗi |
| O6 | **Đạt.** 251 vị trí, nhóm C 24 |

Bảy bộ câu của phần K–N (470.503 dòng) cũng 0 khác biệt. Trong O2 có 12.304 draft vốn đã bị từ chối với `UNREPORTED_DATE` ("một đêm" ngoài đoạn), nay báo `UNREPORTED_NUMBER`. Thứ tự này có sẵn, chữ
số cũng vậy.

Mẫu đo so với master, cho K–N:

| Phép đo | Số dòng | Kết quả |
|---|---:|---|
| `det`, `dry` trên mọi dataset | 3.239 mỗi mode | 0 khác |
| `replay`; `direct` | 3.778; 4.864 | 0 khác |
| Bộ câu sinh tự động của 3e | 34.314 | 0 khác |
| Draft đủ, số bằng chữ và bằng chữ số | 24.638 cặp | 0 khác |
| Draft thiếu một số đếm, bằng chữ | 12.202 | master nhận 3.805; nay nhận 0 |
| Draft thiếu một số đếm, bằng chữ số | 12.202 | 0 nhận, như master |
| Bộ câu H, J của PR #84; E, F, G của PR #83 | 195.780; 44.235 | 0 khác |
| Bộ câu giá và ngày của PR #83 | 156.808 | 306 khác, đều là "4.5 sao", "1.25 phòng" (lỗi M) |
| `ValidatorDraftSweep`, seed 11 và 20261224 | 400.000 | 226 khác: 170 nhận → hỏi lại, 56 chỉ đổi lý do từ chối |

Trong 170 dòng, 114 dòng là câu hỏi, câu so sánh hoặc "tìm lại từ đầu" có số đếm mà draft không báo. Với chữ số, các câu này đã bị từ chối.

Test mới `DroppedNumberWordsTest` có 85 ca, 14 ca cho lỗi O; các ca K, L, M, N giữ nguyên. Trước khi sửa O, 11.922 trên 24.000 draft thiếu một giá
trong test sinh câu được nhận. Các con số sau là của phần K–N, 71 ca. Bản đầu (64 ca) chạy trên code master đỏ 34. Trong đó có mọi cách cắt đoạn của giá X 1–21 triệu và
số đếm 1–99, và 2.000 tổ hợp 2–5 tiêu chí với draft đủ và mọi draft thiếu một tiêu chí, có dấu và không dấu. Không sửa test cũ nào.

## 4. Khác với đề bài

- "một đến hai triệu/đêm": đề ghi là vẫn nhận đúng, nhưng master đã từ chối (`PRICE_DIRECTION`). Giữ nguyên.
- "tối đa 2 triệu cho một phòng một đêm": master đã từ chối (`UNREPORTED_DATE`). Dạng "…/đêm" vẫn được nhận.
- "hai mươi lăm phòng" với draft đủ vẫn bị từ chối vì vượt giới hạn số phòng, như "25 phòng".
- "4 hoặc 5 sao" với cả [4,5] vốn bị từ chối trên master (`NUMBER_MISMATCH`), nay vẫn vậy. "4 sao hoặc 5 sao" vẫn được nhận.

## 5. Phát hiện thêm, chưa sửa

| # | Lỗi | Hậu quả |
|---|---|---|
| 1 | "tối thiểu năm trăm k (một tr; triệu rưỡi; năm trăm), tối đa hai triệu/đêm" hoặc "…, tổng một tỷ", model chỉ báo mức tối đa | 2.000.000 được áp, **phần còn lại bị bỏ, không hỏi lại**. Đề của lỗi O chỉ gồm con số đi với "triệu", "nghìn", "ngàn". "500k" thì bị từ chối đúng. Có sẵn trên master |
| 2 | "ở quận hai phòng đẹp" (không có dấu phẩy) | **Hệ quả mới của K:** "hai phòng" bị coi là số phòng nên hỏi lại; master nhận. "ở quận 2 phòng đẹp" thì master cũng đã hỏi lại. "ba phòng" theo nghĩa "phòng của ba" tương tự |
| 3 | Câu không dấu, từ nhập nhằng sau một từ khác, ví dụ "can nam phong" | Vẫn bị bỏ nếu model không báo, như master |

Để lại theo đề bài: "hai vợ chồng", "hai khách", "ba bé", "cả hai", "một mình", "phòng hai giường", "quận hai", "tầng hai" không bị kiểm. Cả tám
vẫn được nhận khi model chỉ báo giá. "24/12 đến hết 26/12" và "một phòng" thành `rooms = 1` cũng giữ nguyên.

Hai điểm khác với đề của lỗi O, giống hệt `186c1427` nên giữ nguyên: "tam hai trieu/dem" không dấu và "vài trăm nghìn", "trăm nghìn" làm cả câu
không đọc được, nên luôn hỏi lại; "tối đa hai triệu, tối thiểu một triệu/đêm" bị từ chối (`NUMBER_MISMATCH`) dù draft đủ, bằng chữ số cũng vậy.
Khách nhắc lại giá mà bỏ chữ "tối đa" ("…, đúng rồi hai triệu") thì bị hỏi lại nếu đoạn model báo là "tối đa hai triệu", như chữ số.

Bộ sinh câu, driver và kết quả thô nằm trong `ai-agent-eval/.local/dn`, không commit.
