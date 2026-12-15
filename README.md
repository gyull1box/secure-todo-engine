# Secure TODO Engine

JWT로 로그인한 회원이 본인의 TODO를 관리하는 REST API입니다. 필수 API 8개와 제목 검색, 이름 수정, 회원 탈퇴를 제공합니다.

**기술 스택** · Java 21, Spring Boot 3.5.14, Spring Security, Spring Data JPA, SQLite3, Gradle Wrapper 8.14.4, JUnit 5

## 빠른 시작

**JDK 21**을 설치하고 `JAVA_HOME`을 JDK 설치 디렉터리로 지정하세요. 첫 실행에는 Gradle과 의존성을 내려받을 네트워크 연결이 필요합니다. Gradle과 SQLite를 따로 설치하거나 JWT 키를 설정할 필요는 없습니다.

압축을 풀거나 저장소를 복제한 뒤 **`build.gradle`이 있는 폴더**에서 아래 명령을 실행하세요. 첫 명령에서 Java 버전이 21인지 확인하세요. 테스트와 서버 실행은 각각 독립적으로 가능합니다.

### Windows PowerShell

```powershell
& "$env:JAVA_HOME\bin\java.exe" -version
.\gradlew.bat test
.\gradlew.bat bootRun
```

### macOS / Linux

```sh
"$JAVA_HOME/bin/java" -version
chmod +x gradlew
./gradlew test
./gradlew bootRun
```

### 실행 결과 확인

- **테스트**가 끝나면 `BUILD SUCCESSFUL`이 표시됩니다. 상세 결과는 `build/reports/tests/test/index.html`에서 확인하세요.
- **서버** 로그에 `Started TodoApplication`이 나오면 `http://localhost:8080`에서 요청을 받습니다. 서버를 실행한 터미널은 열어 두고 별도 터미널에서 API를 호출하세요. 종료하려면 `Ctrl+C`를 누르세요.
- **DB**는 첫 기동 시 프로젝트 루트에 `todo.db`로 생성됩니다. Spring Boot가 [schema.sql](src/main/resources/schema.sql)을 자동 실행해 `users`, `todos` 테이블과 인덱스를 만듭니다. 재시작 시 기존 데이터는 유지됩니다. 기존 테이블 구조를 변경하는 마이그레이션은 제공하지 않습니다.

**8080 포트가 사용 중이면** 아래 명령 중 하나로 실행하고 이후 예제의 `8080`도 `8081`로 바꾸세요.

| 환경 | 대체 실행 명령 |
|---|---|
| Windows PowerShell | `.\gradlew.bat bootRun --args="--server.port=8081"` |
| macOS / Linux | `./gradlew bootRun --args="--server.port=8081"` |

기동 확인용으로 PowerShell에서는 `curl.exe -i http://localhost:8080/users/me`, macOS / Linux에서는 `curl -i http://localhost:8080/users/me`를 실행하세요. 토큰 없이 호출하므로 **HTTP 401**과 다음 응답이 정상입니다.

```json
{"status":401,"code":"UNAUTHORIZED","message":"인증이 필요합니다."}
```

## 테스트 범위

제출본 기준 **74개 통과**. Gradle이 `test` 프로파일을 적용하며 HTTP 테스트는 임시 포트에서 서버를 시작합니다. 테스트는 컨텍스트별 인메모리 SQLite를 사용하므로 로컬 `todo.db`와 분리됩니다.

| 필수 시나리오 | 테스트 메서드 |
|---|---|
| 회원가입 → 로그인 → 내 정보 조회 | `AuthenticationIntegrationTest.signupLoginAndGetMyProfile` |
| TODO 생성 → 목록·단건 조회 → 수정 → 삭제 | `TodoIntegrationTest.createListReadUpdateDelete` |
| 토큰 없이 보호된 API 요청 시 401 | `AuthenticationIntegrationTest.tokenRequired` |
| 존재하지 않는 TODO 조회·수정·삭제 시 404 | `TodoIntegrationTest.missingTodoReturns404ForAllItemOperations` |

추가로 타인 데이터 접근 차단, 만료·변조 토큰, 검색 특수문자, DB 제약조건, 탈퇴 실패 시 롤백을 검증합니다. `Simulated DB failure`는 탈퇴 도중 오류가 발생해도 회원과 TODO가 함께 보존되는지 확인하기 위해 테스트에서 발생시킨 오류입니다.

## API 목록

요청 본문은 `application/json`입니다. **회원가입과 로그인 외의 모든 요청**에는 `Authorization: Bearer <access_token>` 헤더가 필요합니다.

| 메서드 | 경로 | 입력 | 성공 응답 |
|---|---|---|---|
| POST | `/users/signup` | `email`, `password`, `name` | 201 회원 정보 |
| POST | `/users/login` | `email`, `password` | 200 `{"access_token":"..."}` |
| GET | `/users/me` | — | 200 내 정보 |
| PUT | `/users/me` | `name` | 200 변경된 내 정보 |
| DELETE | `/users/me` | — | 204 회원과 소유 TODO 삭제 |
| POST | `/todos` | `title` 필수, `content`, `completed` 선택 | 201 생성한 TODO |
| GET | `/todos` | — | 200 내 TODO 배열, 최신순 |
| GET | `/todos/search` | 쿼리 `?keyword=API` | 200 제목에 검색어가 포함된 내 TODO 배열 |
| GET | `/todos/{id}` | TODO ID | 200 TODO 한 건 |
| PUT | `/todos/{id}` | `title`, `completed` 필수, `content` 선택 | 200 수정한 TODO |
| DELETE | `/todos/{id}` | TODO ID | 204 본문 없음 |

## 직접 호출하기

서버를 실행한 뒤 **별도 PowerShell 창 하나에서** 아래 블록을 순서대로 실행하세요. 실행할 때마다 임시 이메일을 생성하므로 같은 예제를 반복할 수 있습니다.

### 회원가입

```powershell
$base = 'http://localhost:8080'
$json = 'application/json'
$email = "review-$([guid]::NewGuid().ToString('N'))@example.com"
$password = 'Example123!'
$signup = @{ email = $email; password = $password; name = 'User' } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri "$base/users/signup" -ContentType $json -Body $signup
```

응답의 `id`는 회원 공개 UUID입니다.

```json
{"id":"4daa1364-da34-495f-9d17-9931eaf6f02d","email":"review-0123456789abcdef0123456789abcdef@example.com","name":"User"}
```

### 로그인과 내 정보 조회

로그인 응답에서 토큰을 읽어 같은 회원을 조회하고 이름을 `Reviewer`로 변경합니다.

```powershell
$credentials = @{ email = $email; password = $password } | ConvertTo-Json
$login = Invoke-RestMethod -Method Post -Uri "$base/users/login" -ContentType $json -Body $credentials
$headers = @{ Authorization = "Bearer $($login.access_token)" }
$me = "$base/users/me"
Invoke-RestMethod -Uri $me -Headers $headers
Invoke-RestMethod -Method Put -Uri $me -Headers $headers -ContentType $json -Body '{"name":"Reviewer"}'
```

### TODO 생성부터 삭제까지

목록, 검색, 단건 조회에서 같은 ID를 확인할 수 있습니다. 수정 결과의 `completed`는 `true`이며 삭제 성공 시 응답 본문은 비어 있습니다.

```powershell
$url = "$base/todos"
$todo = Invoke-RestMethod -Method Post -Uri $url -Headers $headers -ContentType $json -Body '{"title":"Review API"}'
$item = "$url/$($todo.id)"
Invoke-RestMethod -Uri $url -Headers $headers
Invoke-RestMethod -Uri "$url/search?keyword=API" -Headers $headers
Invoke-RestMethod -Uri $item -Headers $headers
Invoke-RestMethod -Method Put -Uri $item -Headers $headers -ContentType $json -Body '{"title":"Review API","completed":true}'
Invoke-RestMethod -Method Delete -Uri $item -Headers $headers
```

### 예제 계정 정리

**현재 토큰의 회원과 해당 회원의 모든 TODO를 영구 삭제합니다.** 위에서 만든 임시 계정으로만 실행하세요. 탈퇴 후 해당 토큰으로 다시 요청하면 401을 반환합니다.

```powershell
Invoke-RestMethod -Method Delete -Uri $me -Headers $headers
```

## 입력 규칙과 오류 응답

- **회원** — 이메일은 앞뒤 공백을 제거하고 소문자로 저장합니다. 이메일은 최대 254자, 이름은 앞뒤 공백 제거 후 1~50자입니다. 비밀번호는 8자 이상, UTF-8 기준 72바이트 이하이며 공백만 입력할 수 없습니다. BCrypt로 해싱합니다.
- **인증** — HS256 액세스 토큰은 1시간 동안 유효합니다. 기본 설정은 기동마다 새 키를 생성하므로 재시작 후 다시 로그인하세요. 키를 유지하려면 32바이트 이상의 무작위 키를 표준 Base64로 인코딩해 실행 전에 `JWT_SECRET` 환경변수에 지정하세요.
- **TODO** — 제목은 앞뒤 공백 제거 후 1~100자, 내용은 최대 5,000자입니다. 생성 시 `completed` 기본값은 `false`입니다. PUT은 전체 교체이므로 `content`를 생략하면 기존 내용이 지워집니다. 생성·수정 시각은 UTC 밀리초 단위입니다.
- **검색** — 제목에서 `%`, `_`, `!`도 문자 그대로 찾습니다. `%`는 `/todos/search?keyword=%25`로 요청하세요. 일치하는 항목이 없으면 빈 배열을 반환합니다.

오류 응답에는 `status`, `code`, `message`가 포함됩니다. 필드 검증 실패 시 `errors` 배열에 상세 사유를 담습니다.

| HTTP | 오류 코드 | 발생 조건 |
|---|---|---|
| 400 | `INVALID_REQUEST`, `VALIDATION_FAILED` | 검색어 누락·공백, 필수 필드 누락 등 |
| 401 | `INVALID_CREDENTIALS`, `UNAUTHORIZED` | 로그인 실패, 토큰 누락·만료·변조, 탈퇴한 회원의 토큰 |
| 404 | `TODO_NOT_FOUND` | 존재하지 않거나 다른 회원이 소유한 TODO |
| 409 | `EMAIL_ALREADY_EXISTS`, `TODO_OWNER_CONFLICT` | 중복 이메일, 인증 후 저장 시점에 소유자 참조가 유효하지 않은 경우 |

[설계와 구현 근거](SPEC.md) · [AI 활용 및 검증 기록](prompts/used_prompts.md)
