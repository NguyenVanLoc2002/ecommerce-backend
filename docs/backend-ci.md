# Backend CI

Workflow `Backend architecture` chạy job `backend-ci` trên GitHub Actions Linux khi có pull request vào `dev` hoặc `main`, và khi push hai nhánh này. Job tiếp tục chạy các gate độc lập sau lỗi và giữ trạng thái thất bại nếu bất kỳ gate bắt buộc nào lỗi. Mở tab Checks của PR để đối chiếu tên job và SHA trước khi dùng tên này trong branch protection. [Issue #105](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/105)

## Chạy từ checkout mới

Cần Temurin 17, Python 3, Docker daemon và quyền tải dependency từ Maven Central và Docker Hub. Dùng Maven Wrapper của repo. Testcontainers tạo MariaDB 11.4 riêng cho test; các test cần Redis thật tự tạo Redis 7.2. Dùng checkout sạch, với lịch sử đầy đủ cho `origin/dev`. Với push vào `dev`, workflow dùng tip trước push làm mốc Spotless để kiểm tra phần thay đổi vừa được push.

```bash
git status --short --branch
git fetch origin +refs/heads/dev:refs/remotes/origin/dev
git rev-parse HEAD origin/dev
git merge-base HEAD origin/dev
java -version
bash ./mvnw -v
docker info --format '{{.ServerVersion}}'

reports=$(mktemp -d)
bash ./mvnw -B -ntp spotless:check
bash ./mvnw -B -ntp -Dtest=ModularArchitectureTest test
python3 .github/scripts/backend-junit.py "$reports" architecture

bash ./mvnw -B -ntp -Dapi.version=1.44 clean verify
python3 .github/scripts/backend-junit.py "$reports" verify

rm -rf target/surefire-reports target/failsafe-reports
bash ./mvnw -B -ntp -Dapi.version=1.44 -Dtest=FlywayMigrationCheck test
python3 .github/scripts/backend-junit.py "$reports" flyway

docker build --load -t ecommerce-backend:ci .
docker image rm ecommerce-backend:ci
git status --short --branch
```

Nếu checkout shallow, chạy `git fetch --unshallow origin +refs/heads/dev:refs/remotes/origin/dev` trước Spotless. Docker API 1.44 tương thích với client Testcontainers hiện tại và Docker Engine 29. Testcontainers dọn container và volume test sau mỗi lần chạy. Giữ Ryuk bật.

Gate Flyway tạo MariaDB mới, xác nhận history rỗng, chạy migrate và validate, kiểm tra các mục đã áp dụng và xác nhận lần migrate thứ hai áp dụng 0 migration. Maven `verify` chạy các bài unit và integration theo cấu hình Surefire, bao gồm lifecycle MariaDB ở #23 và security với Redis thật. [Issue #23](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/23)

Các skip dự kiến gồm `ProductSearchPerformanceIntegrationTest`, `Issue34HttpAcceptanceLabTest` và hai bài benchmark trong `MockPaymentCommerceLifecycleIntegrationTest`. Các bài đó cần bật system property và chuẩn bị dữ liệu hoặc trình duyệt riêng. Job báo lỗi khi Docker thiếu hoặc bất kỳ bài bắt buộc nào bị skip.

Tải `backend-ci-junit` ở cuối trang Actions run. Artifact giữ tên bộ test, tên ca, thời gian và kết quả từ XML Surefire và Failsafe khi có. Xem log từng bước nếu cần chẩn đoán. Có thể tái hiện negative test trên nhánh tạm bằng cách thêm trailing whitespace vào một fixture Java đã được theo dõi, chạy lại `spotless:check` và kiểm tra lệnh trả mã khác 0 với thông báo lỗi định dạng đúng file. Khôi phục fixture và chạy lại để kiểm tra exit 0.

`ModularArchitectureTest` sử dụng baseline đã duyệt trong #102. [Issue #102](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/102)
