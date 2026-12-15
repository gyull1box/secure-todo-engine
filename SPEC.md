# JWT TODO API 설계 명세

2026-09-14 과제 기준. 이 문서는 구현 전 결정과 인수 조건을 기록한다.

## 기술 선택과 SQLite 제약

Java 21, Spring Boot 3.x, Gradle Wrapper, Spring Data JPA, Spring Security, SQLite3, JUnit 5와 TestRestTemplate를 사용한다. STEP 02에서 Boot 3.5.14와 Gradle 8.14.4를 검증했다. STEP 05에서 Spring Security를 추가하고 임시 포트에서 HTTP 통합 테스트를 실행했다.

| 결정 | 이유와 비용 | 확인 방법 |
|---|---|---|
| `org.xerial:sqlite-jdbc`와 `org.hibernate.orm:hibernate-community-dialects` 사용 | [SQLiteDialect](https://docs.hibernate.org/stable/core/dialect/)는 별도 모듈에 있다. Hibernate Core와 같은 버전으로 맞춰야 한다. | Gradle 의존성 트리에서 버전을 확인하고 `org.hibernate.community.dialect.SQLiteDialect`로 기동한다. |
| 로컬은 `jdbc:sqlite:todo.db`, 양쪽 프로파일 모두 `ddl-auto: none`과 자동 `schema.sql` 초기화 | 빈 디렉터리에서 자동 생성하고 재시작 시 데이터를 유지한다. 복잡한 스키마 변경은 별도 마이그레이션이 필요할 수 있다. | 수동 SQL 없이 첫 기동 후 두 테이블과 제약조건을 확인하고 재기동 후 기존 행을 조회한다. |
| 두 테이블의 내부 키는 Long, `GenerationType.IDENTITY` | SQLite의 `INTEGER PRIMARY KEY`를 활용한다. INSERT 후 키를 받아야 하므로 배치 삽입에 불리하다. | 실제 DDL과 회원 및 TODO 연속 저장 후 반환된 ID, 재조회 결과를 대조한다. |
| JWT의 `sub`에는 별도의 고유 UUID 사용 | SQLite는 삭제된 [정수 키를 재사용](https://www.sqlite.org/autoinc.html)할 수 있다. UUID 열과 인증 시 조회 비용을 감수해 탈퇴 전 토큰이 새 계정에 연결되지 않도록 한다. | 탈퇴 후 같은 이메일로 재가입한다. 이전 토큰은 401, 새 토큰은 자기 정보만 반환해야 한다. |
| 테스트는 `test` 프로파일, `jdbc:sqlite:file:todo-${random.uuid}?mode=memory&cache=shared` | [인메모리 DB](https://www.sqlite.org/inmemorydb.html)는 컨텍스트별 이름을 사용해 동일 URI에서만 공유한다. 마지막 연결이 닫히면 사라진다. Hikari 풀 크기를 1로 제한하고 컨텍스트 동안 연결을 유지한다. 병렬 DB 테스트에는 적합하지 않다. | 테스트에서 JDBC URL을 확인하고 각 테스트의 트랜잭션을 롤백한다. 반복 실행 전후 로컬 DB 불변을 확인한다. 같은 URI의 별도 JDBC 연결에서 스키마 공유를 확인한다. |

## 데이터 모델

- `users`는 id(PK), subject(UUID 문자열, TEXT, UNIQUE), email(정규화 후 UNIQUE), password_hash, name, created_at, updated_at을 둔다.
- `todos`는 id(PK), user_id(FK → users.id), title, content, completed(기본 false), created_at, updated_at을 둔다. content만 NULL을 허용한다.
- 목록 조회에 맞춰 `todos(user_id, created_at, id)` 인덱스를 둔다. 모든 연결에서 [외래 키 검사](https://www.sqlite.org/foreignkeys.html)를 활성화하고 잘못된 user_id 삽입이 실패하는지 확인한다.
- 탈퇴 시 한 트랜잭션에서 본인 TODO를 먼저 삭제하고 계정을 삭제한다. 실패하면 모두 롤백한다.

## 패키지별 책임

| 패키지 | 책임 |
|---|---|
| `global.common` | BaseTimeEntity로 생성·수정 시각 기록 |
| `global.security` | Stateless 인증, JWT 검증, 사용자 조회, 인증 실패 처리 |
| `global.error` | ErrorCode, 공통 오류 DTO, RestControllerAdvice |
| `domain.user` | 회원가입, 로그인, 본인 정보 관리 |
| `domain.todo` | 소유자 범위 안에서 CRUD와 검색 |

도메인 내부는 controller, dto, service, entity, repository로 나눈다. 컨트롤러는 입력 검증과 응답 변환을 맡고 서비스는 트랜잭션과 업무 규칙을 담당한다. 엔티티는 직접 직렬화하지 않는다.

## 인증과 소유권

- 가입과 로그인만 공개한다. 비밀번호는 BCrypt로 해싱하고 로그와 응답에서 비밀번호, 해시, 토큰을 제외한다. 토큰은 로그인 성공 응답에서만 발급한다.
- Bearer JWT의 허용 서명 알고리즘, 서명, 만료(1시간), subject를 검증한다. 현재 존재하는 회원을 조회해 내부 userId를 인증 객체에 넣는다.
- [BOLA 방어](https://owasp.org/API-Security/editions/2023/en/0xa1-broken-object-level-authorization/)를 위해 요청 DTO에 소유자 필드를 두지 않는다. 생성 시 인증 객체에서 소유자를 지정한다. 단건 조회·수정·삭제는 모두 `findByIdAndUserId(id, userId)`로 조회한 엔티티에만 수행한다. 목록과 검색에도 userId 조건을 적용한다.
- 필터 단계의 인증 오류는 AuthenticationEntryPoint에서, MVC 오류는 RestControllerAdvice에서 처리한다. 두 경로 모두 `{"status":404,"code":"TODO_NOT_FOUND","message":"TODO를 찾을 수 없습니다."}` 형태를 따른다.
- 입력 오류는 400, 로그인 실패와 인증 누락·만료·변조는 401, 미존재 및 타인 TODO는 동일한 404, 이메일 중복은 409로 처리한다.

필드 검증 실패는 VALIDATION_FAILED와 errors 배열에 field, message를 반환한다. 형식 오류는 INVALID_REQUEST로 구분한다. 지원하지 않는 메서드(405)와 미디어 타입(415)은 원래 상태와 관련 헤더를 유지한다. 예상하지 못한 오류(500)는 공개용 메시지만 반환한다.

### STEP 05 인증 구현

- Spring Security Resource Server의 BearerTokenAuthenticationFilter와 Nimbus JWT 검증기를 사용한다. 허용 알고리즘은 HS256이며 만료 검증 유예 시간은 0초다. 토큰에는 sub, iat, exp만 담는다.
- JWT_SECRET은 Base64로 인코딩한 최소 32바이트 키다. 값이 없으면 SecureRandom으로 32바이트 키를 생성한다. 임시 키를 사용한 경우 재기동 후 기존 토큰은 무효다.
- 로그인은 정규화한 email로 조회한다. 미등록 이메일에도 대체 해시로 BCrypt 비교를 수행한다. 자격 증명 불일치는 401 INVALID_CREDENTIALS, 입력 형식 오류는 400으로 처리한다.
- 헤더의 Bearer 토큰만 인증에 사용하며 쿠키 기반 인증을 사용하지 않아 CSRF 검사를 비활성화했다. 보호된 요청마다 UUID로 현재 회원을 조회한다. 인증 객체에는 내부 ID와 공개 프로필을 보관한다. 인증 실패는 401 UNAUTHORIZED 및 WWW-Authenticate Bearer로 응답한다.

### 인증 흐름과 제약

1. POST 회원가입과 로그인만 공개한다. 폼 로그인, HTTP Basic, 기본 로그아웃과 요청 캐시를 끄고 세션에 인증을 저장하지 않는다.
2. Spring Security 기본 필터가 Bearer 헤더를 파싱하므로 별도 필터에서 같은 처리를 반복하지 않는다. NimbusJwtEncoder는 HmacSHA256 키와 HS256 헤더로 서명한다. NimbusJwtDecoder가 서명을 확인하고 검증기가 exp와 비어 있지 않은 sub를 요구한다.
3. UserJwtAuthenticationConverter가 sub로 회원을 조회해 AuthenticatedUser에 내부 userId와 공개 프로필을 담는다. 해당 UUID가 사라지면 InvalidBearerTokenException을 던져 AuthenticationEntryPoint에서 401로 응답한다. 같은 이메일로 재가입한 사용자에게 이전 권한을 넘기지 않는다.

매 요청마다 회원 조회가 필요하다. 현재 개별 토큰을 조기 폐기하는 기능은 없다. 향후 다중 서버 운영 시에는 인스턴스 간 키를 공유하고 교체 시점을 관리해야 한다. [로그인 및 내 정보 조회 예시](README.md#로그인과-내-정보-조회)를 참고한다.

## 회원가입 정책

- email, password, name은 모두 필수다. 이메일은 앞뒤 공백 제거 후 Locale.ROOT 소문자로 통일하고 형식과 최대 254자를 검증한다. 이름은 앞뒤 공백 제거 후 1~50자로 제한한다.
- 비밀번호는 공백을 제거하거나 길이를 잘라내지 않는다. 공백만 있는 값은 거부하며 최소 8개 유니코드 코드 포인트와 최대 72 UTF-8 바이트를 검증한다.
- BCrypt 해싱 후 저장한다. 가입 시 users.email 고유 제약 위반만 409 EMAIL_ALREADY_EXISTS로 변환한다. 201 응답에는 공개 UUID인 id와 email, name만 포함한다.

BCrypt의 입력 한도를 넘는 문자열을 잘라내면 서로 다른 비밀번호가 같은 입력으로 처리될 수 있어 한도를 넘는 값을 거부한다. 해싱은 서비스 트랜잭션을 열기 전에 마치고 TransactionTemplate 안에서 saveAndFlush를 호출한다. SQLite JDBC의 이메일 고유 제약 오류 문구를 확인해 409로 변환한다. 드라이버 버전 변경 시 문구가 바뀌면 500으로 처리될 수 있으므로 중복 가입 테스트를 재실행한다.

회원가입 요청과 응답 예시는 [README](README.md#회원가입)에 있다.

## API 계약

| 구분 | 요청 | 입력 | 성공 |
|---|---|---|---|
| 필수 | POST /users/signup | email, password, name | 201 회원 정보 |
| 필수 | POST /users/login | email, password | 200 `{"access_token":"..."}` |
| 필수 | GET /users/me | 없음 | 200 회원 정보 |
| 필수 | POST /todos | title, 선택 content 및 completed | 201 생성한 TODO |
| 필수 | GET /todos | 없음 | 200 배열 |
| 필수 | GET /todos/{id} | 경로 ID | 200 TODO |
| 필수 | PUT /todos/{id} | title, completed, 선택 content | 200 수정한 TODO |
| 필수 | DELETE /todos/{id} | 경로 ID | 204 본문 없음 |
| 가산점 | GET /todos/search?keyword= | 공백이 아닌 keyword | 200 검색 결과 배열 |
| 가산점 | PUT /users/me | name | 200 수정한 회원 정보 |
| 가산점 | DELETE /users/me | 없음 | 204 본문 없음 |

제목은 공백 제거 후 1~100자, 내용은 최대 5,000자다. 목록과 검색은 생성일시와 ID 내림차순으로 정렬한다. 빈 결과는 빈 배열이다. 검색은 제목 부분 일치로 정의한다. 바인딩한 LIKE 패턴에 `ESCAPE '!'`를 적용하고 입력의 `!`, `%`, `_`를 순서대로 `!!`, `!%`, `!_`로 치환한다.

## STEP 06 TODO 저장과 응답

- 생성·수정 DTO에서 title이 null이면 그대로 검증기에 전달하고 그 외에는 trim()을 적용한다. 누락·null·빈 제목은 400 VALIDATION_FAILED로 처리한다.
- getReferenceById로 회원 프록시를 연결하고 saveAndFlush로 INSERT를 실행한다. 인증 시점에 회원이 없으면 401이다. 인증 후 TODO 저장 중 SQLite 외래 키 위반이 발생하면 409 TODO_OWNER_CONFLICT를 반환하고 트랜잭션을 롤백한다.
- BaseTimeEntity의 @PrePersist에서 createdAt과 updatedAt을 같은 밀리초 값으로 설정한다. @PreUpdate에서는 updatedAt만 밀리초 단위로 갱신한다. 응답 DTO는 저장 시점의 Instant를 그대로 사용한다.
- 인증된 회원의 내부 ID로 생성·조회 범위를 정한다. 본문에 임의의 userId가 있어도 소유자를 지정하거나 변경할 수 없다.
- 생성 시 completed를 생략하면 false다. PUT은 전체 교체로 처리하며 content를 생략하면 null로 저장한다. 수정 시 변경사항을 flush한 뒤 응답을 만들어 updatedAt에 변경 시각을 반영한다.
- 응답은 id, title, content, completed, createdAt, updatedAt으로 한정한다. 시간은 SQLite에서 재조회하는 값과 일치하도록 UTC ISO 8601 밀리초 정밀도로 반환한다.
- 단건 조회, 수정, 삭제에서 타인 소유와 미존재 항목은 모두 404 TODO_NOT_FOUND로 처리한다. 삭제 성공 시 204와 빈 본문을 반환한다.

## STEP 07 검색과 회원 관리

- 검색어 양끝 공백을 제거한다. 누락·빈 문자열·공백만 있는 요청은 400 INVALID_REQUEST로 처리한다. 별도 경로 /todos/search와 숫자 ID 단건 조회를 함께 지원한다.
- keyword가 없으면 Spring MVC의 MissingServletRequestParameterException을 GlobalExceptionHandler의 공통 400 처리에서 변환한다. 세 경우 모두 status, code, message가 같다.
- PUT /users/me는 name만 변경한다. 가입과 동일하게 양끝 공백 제거 후 1~50자를 허용하며 검증 실패 시 400 VALIDATION_FAILED를 반환한다. 이름은 JWT에 담지 않으므로 다음 요청부터 기존 토큰으로 변경된 이름을 조회한다.
- 이름 변경은 트랜잭션 안에서 인증된 UUID로 회원을 조회해 변경 감지를 사용한다. 탈퇴는 같은 UUID를 두 DELETE의 조건으로 사용한다. 첫 문장은 서브쿼리로 소유자 ID를 찾아 TODO를 일괄 삭제하고 두 번째 문장은 회원을 삭제한다. 회원 삭제 실패 또는 삭제 건수 0이면 전체를 롤백한다.
- TODO 일괄 삭제 직전에 변경을 반영하고 직후 영속성 컨텍스트를 비운다. 회원 삭제에는 엔티티를 다시 읽을 필요가 없다. 탈퇴한 회원의 UUID로는 JWT 인증이 더 이상 성공하지 않는다.
- 롤백 테스트는 별도 JDBC 연결에서 공유 인메모리 DB에 일반 트리거를 만든다. 생성 연결을 닫고 HTTP 요청을 보낸 다음 finally에서 트리거를 제거한다. 운영 스키마에는 트리거를 생성하지 않는다.

## 구현 순서와 완료 기준

1. **P0 환경** — Wrapper, 프로파일, 엔티티를 구성한다. 자동 테이블 생성, ID 반환, 외래 키 적용, 테스트 DB 격리를 먼저 확인한다.
2. **P0 인증** — 공통 오류와 회원 API를 구현한다. 가입 → 로그인 → 발급 토큰으로 내 정보 조회, 토큰 누락 시 401을 실제 HTTP 요청으로 검증한다.
3. **P0 TODO** — 생성 → 목록 → 수정 → 삭제와 없는 ID의 404를 검증한다. 사용자 두 명으로 타인 단건 접근이 모두 404인지, 원본이 보존되는지, 목록에 섞이지 않는지 확인한다.
4. **P1 확장** — 검색, 회원 수정과 탈퇴를 구현한다. /todos/search와 숫자 경로 구분, 특수문자 검색, 타인 결과 제외, 중복 가입, 만료·변조 토큰, 탈퇴와 재가입을 검증한다.
5. **P0 제출** — README에 스택, 실행법, 테스트법, API를 기록하고 prompts/used_prompts.md에 실제 검증 결과를 추가한다. build/, target/, .gradle/, DB 및 비밀값을 제외한 이름_springboot.zip을 새 디렉터리에 풀어 README 명령만으로 기동과 테스트를 재현한다.
