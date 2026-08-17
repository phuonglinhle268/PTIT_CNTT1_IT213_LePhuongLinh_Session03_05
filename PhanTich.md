1. Mục tiêu

Khi sử dụng BeanOutputConverter để chuyển output của LLM thành Java object, mô hình có thể trả về JSON không hợp lệ.

Luồng lỗi:

LLM
↓
JSON sai định dạng
↓
BeanOutputConverter.convert()
↓
Jackson parse/deserialization error

Nếu không xử lý exception, luồng ETL có thể dừng và API có thể trả lỗi 500.

Giải pháp của bài toán là xây dựng Error Feedback Loop:

Raw Text
↓
LLM
↓
JSON
↓
BeanOutputConverter
↓
SUCCESS ─────────────→ CandidateExtraction
│
│ FAIL
▼
Jackson error message
↓
Đưa lỗi vào Prompt
↓
LLM sửa JSON
↓
BeanOutputConverter
↓
SUCCESS / RETRY

2. Cơ chế hoạt động

Service thực hiện:

Nhận rawText.

Tạo BeanOutputConverter<CandidateExtraction>.

Lấy format JSON bằng converter.getFormat().

Gửi prompt cho ChatModel.

Nhận text JSON từ LLM.

Gọi converter.convert(response).

Nếu thành công → trả về CandidateExtraction.

Nếu thất bại:

bắt exception;

lấy exception.getMessage();

đưa thông báo lỗi vào prompt;

yêu cầu LLM sửa output;

gọi lại model.

Nếu hết số lần retry → trả về fallback mặc định.

Theo Spring AI, BeanOutputConverter cung cấp getFormat() để lấy hướng dẫn format và convert(String) 
để chuyển output text của LLM thành object Java. 
Structured output là cơ chế best-effort nên model vẫn có thể không tuân thủ format yêu cầu.

3. Dữ liệu và fallback

Sử dụng CandidateExtraction:

public record CandidateExtraction(
String fullName,
String phone,
String email,
List<String> skills,
int yearsExperience
) {}

Fallback:

fullName        = ""
phone           = ""
email           = ""
skills          = []
yearsExperience = 0

Fallback không nên được hiểu là dữ liệu ứng viên hợp lệ. 
Tầng phía trên nên đánh dấu kết quả là failed extraction hoặc chuyển sang Human-in-the-loop review.

4. Error Feedback Loop

Ví dụ LLM trả JSON bị thiếu dấu }:

{
"fullName": "Nguyen Van An",
"phone": "0901234567",
"email": "an@example.com",
"skills": ["Java", "Spring Boot"],
"yearsExperience": 3

Khi gọi:

converter.convert(response);

Jackson có thể phát hiện JSON không hợp lệ.

Service lấy:

exception.getMessage()

và đưa vào prompt retry:

YOUR PREVIOUS OUTPUT FAILED TO PARSE.

PARSER ERROR:
Unexpected end-of-input: expected close marker for Object

CORRECTION REQUIRED:
- Fix the JSON syntax.
- Return the complete JSON object.
- Do not add Markdown.
- Do not explain the correction.
- Return only valid JSON.

LLM sau đó được yêu cầu tạo lại output.

5. Số lần retry

Trong thiết kế này:

maxRetries = số lần thử lại sau lần gọi đầu tiên

Ví dụ:

maxRetries = 0 → 1 lần gọi LLM
maxRetries = 1 → tối đa 2 lần gọi
maxRetries = 2 → tối đa 3 lần gọi
maxRetries = 3 → tối đa 4 lần gọi

Cách hiểu này phù hợp với thuật ngữ retry: lần gọi đầu tiên không tính là retry.

6. Sơ đồ xử lý

                    ┌─────────────────┐
                    │    rawText      │
                    └────────┬────────┘
                             │
                             ▼
                    ┌─────────────────┐
                    │   Build Prompt  │
                    └────────┬────────┘
                             │
                             ▼
                    ┌─────────────────┐
                    │    ChatModel    │
                    └────────┬────────┘
                             │
                             ▼
                    ┌─────────────────┐
                    │   LLM Output    │
                    └────────┬────────┘
                             │
                             ▼
                    ┌─────────────────┐
                    │ BeanOutput      │
                    │ Converter       │
                    └────────┬────────┘
                             │
                    ┌────────┴────────┐
                    │                 │
                  SUCCESS           ERROR
                    │                 │
                    ▼                 ▼
          CandidateExtraction   exception.getMessage()
                                      │
                                      ▼
                               Error Feedback
                                      │
                                      ▼
                                  ChatModel
                                      │
                                      ▼
                                    RETRY
                                      │
                         ┌────────────┴────────────┐
                         │                         │
                     SUCCESS                  Still ERROR
                         │                         │
                         ▼                         ▼
                CandidateExtraction          Fallback
                                             Default Record

7. Ưu điểm

7.1. Tăng khả năng chịu lỗi

Thay vì:

JSON lỗi
↓
Exception
↓
HTTP 500

hệ thống có:

JSON lỗi
↓
Phân tích lỗi
↓
LLM sửa
↓
Parse lại

Một lỗi format nhất thời không nhất thiết làm toàn bộ ETL thất bại.

7.2. Phù hợp với model không ổn định

Một số model nhỏ/local có thể không tuân thủ JSON tuyệt đối. 
Error feedback cung cấp thêm thông tin cụ thể về lỗi parse để model điều chỉnh output.

7.3. Có thể xử lý lỗi syntax tốt hơn

Các lỗi như:

Missing closing brace
Invalid JSON
Unexpected end-of-input

là những trường hợp Error Feedback Loop đặc biệt hữu ích.

8. Nhược điểm về latency

Đây là trade-off lớn nhất.

Nếu lần đầu thành công:

LLM call
↓
Convert
↓
Done

Latency gần bằng một lần gọi model.

Nếu lần đầu thất bại:

LLM call
↓
Convert ERROR
↓
Retry
↓
LLM call
↓
Convert

Latency gần:

T1 + T2

Nếu có nhiều retry:

T1 + T2 + T3 + ...

Ví dụ mỗi LLM call mất khoảng 5 giây:

0 retry → ~5 giây
1 retry → ~10 giây
2 retry → ~15 giây
3 retry → ~20 giây

Do đó không nên đặt maxRetries quá cao.

9. Trade-off về chi phí token

Mỗi retry tạo thêm:

input tokens;

output tokens;

thời gian xử lý.

Nếu prompt retry chứa:

rawText
+
formatInstructions
+
previous error

thì input token của mỗi lần gọi có thể khá lớn.

Ví dụ:

Initial request
→ 1 lần LLM call

Retry 1
→ thêm 1 lần LLM call

Retry 2
→ thêm 1 lần LLM call

Nếu tỷ lệ JSON lỗi cao, chi phí token sẽ tăng đáng kể.

Có thể giảm chi phí bằng cách:

giới hạn maxRetries;

chỉ gửi error message cần thiết;

không đưa quá nhiều output cũ vào prompt;

dùng model có khả năng structured output tốt hơn;

sử dụng native JSON/structured output khi provider hỗ trợ.

10. Trade-off về độ tin cậy

Self-Healing không đồng nghĩa với dữ liệu chắc chắn đúng.

Lỗi syntax

Ví dụ:

Missing }

Self-Healing phù hợp.

Lỗi semantic

CV ghi:

Có 3 năm kinh nghiệm

nhưng LLM trả:

"yearsExperience": 30

JSON vẫn hợp lệ nên:

converter.convert(...)

có thể thành công.

Self-Healing không nhất thiết phát hiện được lỗi này.

Vì vậy cần kết hợp:

LLM
↓
BeanOutputConverter
↓
Business Validation
↓
Database

Ví dụ:

yearsExperience >= 0
yearsExperience <= 50
email đúng format
fullName không rỗng

11. Không retry vô hạn

Không nên:

while (true) {
callLLM();
retry();
}

Vì có thể dẫn đến:

chi phí token tăng không giới hạn;

latency không giới hạn;

request giữ tài nguyên quá lâu;

tăng tải lên LLM provider.

Phải luôn giới hạn:

maxRetries

và có fallback.

12. Fallback Strategy

Sau khi vượt quá số lần retry:

LLM
↓
ERROR
↓
Retry 1
↓
ERROR
↓
Retry 2
↓
ERROR
↓
Fallback

Fallback:

new CandidateExtraction(
"",
"",
"",
List.of(),
0
)

Tầng phía trên có thể:

ghi log;

đánh dấu CV cần review;

đưa vào dead-letter queue;

yêu cầu Human-in-the-loop;

lưu trạng thái FAILED_EXTRACTION.

13. So sánh tổng hợp

Tiêu chí

Không Self-Healing

Có Self-Healing

Code

Đơn giản

Phức tạp hơn

Latency

Thấp

Có thể tăng

Chi phí token

Thấp

Tăng khi retry

Khả năng chịu lỗi format

Thấp

Cao hơn

HTTP 500 do JSON lỗi

Dễ xảy ra

Giảm

Độ tin cậy

Phụ thuộc output đầu tiên

Tốt hơn với lỗi syntax

Lỗi semantic

Cần validation

Vẫn cần validation

Production

Đơn giản nhưng dễ fail

Tốt hơn nếu giới hạn retry

14. Kiến trúc khuyến nghị

Raw Resume
↓
ChatModel
↓
BeanOutputConverter
↓
Parse Error?
│
├── No ───────────────→ CandidateExtraction
│
└── Yes
↓
exception.getMessage()
↓
Error Feedback Prompt
↓
Retry
│
├── Success → CandidateExtraction
│
└── Exhausted → Fallback
↓
Human Review / Failed Queue

Sau khi parse thành công:

CandidateExtraction
↓
Business Validation
↓
Valid?
├── No → Reject / Human Review
└── Yes
↓
JPA
↓
Database

15. Kết luận

Self-Healing Error Feedback Loop phù hợp để xử lý lỗi output JSON của LLM.

Công thức:

LLM
↓
convert()
↓
Exception?
├── No → Success
└── Yes
↓
exception.getMessage()
↓
Error Feedback Prompt
↓
Retry LLM

Ưu điểm:

giảm lỗi format;

tăng khả năng chịu lỗi;

giảm các HTTP 500 do output không parse được.

Nhược điểm:

tăng latency;

tăng token và chi phí;

không đảm bảo sửa được lỗi semantic;

cần giới hạn retry.

Giải pháp Production nên kết hợp:

Prompt + BeanOutputConverter
+
Bounded Retry
+
Error Feedback
+
Business Validation
+
Fallback / Human Review

Spring AI hiện cũng có native structured output và schema validation cho một số provider/model, 
có thể giúp giảm nhu cầu tự xây dựng retry. 
Tuy nhiên khả năng hỗ trợ phụ thuộc model/provider và structured output vẫn cần được kiểm thử thực tế.