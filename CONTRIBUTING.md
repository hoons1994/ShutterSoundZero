# Shutter Sound Zero 기여 가이드

Shutter Sound Zero에 관심을 가져주셔서 감사합니다.

이 프로젝트는 Samsung Galaxy 기기의 Android Wireless Debugging, 로컬 ADB 통신, 시스템 설정값 변경을 다루기 때문에 일반적인 UI 앱보다 작은 변경도 실제 기기 동작에 영향을 줄 수 있습니다. 변경 사항은 가능한 한 작게 나누고, 자동 검사와 실기기 확인을 함께 거치는 것을 권장합니다.

## 기여 전에 확인해 주세요

- 일반 버그는 GitHub의 **Bug report** Issue Form을 사용해 주세요.
- 보안 취약점은 공개 Issue에 자세한 재현 정보나 민감정보를 올리지 말고 [`SECURITY.md`](SECURITY.md)의 절차를 따라 주세요.
- IMEI, 일련번호, Wi-Fi 비밀번호, 무선 디버깅 페어링 코드, RSA 개인키, keystore, 서명 비밀번호 같은 민감정보를 Issue, PR, 로그, 스크린샷에 포함하지 마세요.

## 개발 환경

기본 개발 환경은 다음을 기준으로 합니다.

- JDK 17
- Android Studio 또는 동등한 Android 개발 환경
- Android SDK 37 / Android 17 빌드 환경
- Gradle Wrapper 사용
- Samsung Galaxy 실기기 권장

프로젝트에 포함된 Gradle Wrapper를 사용해 빌드해 주세요. 시스템에 별도 설치된 Gradle 버전에 의존하지 않는 것을 권장합니다.

## 코드 구조와 책임 경계

Gradle 모듈은 `app`을 유지하며, 기능과 플랫폼 연동의 책임을 다음과 같이 나눕니다.

- `camera`: 카메라 설정 적용·검증·저장 정책을 담당합니다. 홈·설정·타일은 공통 `ChangeCameraMute`를 호출하고, 적용 성공과 무선 디버깅 종료 실패를 구분해 표시합니다.
- `core/adb`: 연결·탐색·페어링·명령 실행과 자원 정리를 담당합니다. 카메라 설정 및 권한 정책은 `CameraSettingsRepository`에서 명령 세션을 이용해 처리합니다. 세션은 전달받은 블록 밖에 보관하지 않습니다.
- `core/coordination`: ADB 작업과 무선 디버깅 종료 사이의 동시 실행을 조정합니다. 명령 세션의 직렬화·취소·정리 경계를 우회하지 않습니다.
- `pairing`: Android에 의존하지 않는 `PairingWorkflow`와 알림·진단을 연결하는 `PairingWorkflowFeedback`을 구분합니다. 서비스는 생명주기와 작업 세대를 관리하며, 현재 세대의 이벤트만 반영합니다.
- `ui`: 화면 진입·권한 요청과 표시용 컴포넌트를 구분합니다. 기기 설정 관찰은 화면 수명에 맞춰 등록·해제하고, 조회할 수 없는 상태를 꺼짐으로 처리하지 않습니다.
- `data/model`, `theme`: 저장 가능한 설정 모델과 테마 표현을 구분합니다. 테마는 저장소를 직접 조회하지 않고 `ui/AppTheme`에서 전달한 모드를 사용합니다.
- `logging`, `diagnostics`: 공통 진단 기록과 앱 전체 진단 정보 수집을 구분합니다. ADB 등 하위 계층은 진단 정보 수집기에 의존하지 않습니다.
- `update`: 정식 릴리즈 조회와 버전 비교를 담당합니다. 설정 화면의 ViewModel은 사용자가 요청한 조회의 상태만 관리하고, 화면은 결과 표시와 릴리즈 페이지 열기를 담당합니다.

`AppDependencies`에서 Android 구현을 조립하고, 공통 작업에는 필요한 동작을 생성자로 전달합니다. 작업 순서·실패·취소는 JVM 테스트로 검증하고, 화면·알림·기기 설정 연동은 계측 테스트와 Galaxy 기기에서 별도로 확인합니다.

## 브랜치 전략

`main` 브랜치에 직접 작업하지 말고 목적이 분명한 짧은 브랜치를 만들어 주세요.

권장 예시:

```text
feature/pairing-improvement
fix/android17-local-network
fix/reboot-restore
refactor/adb-manager
chore/update-compose
docs/update-testing-guide
ci/android-validation
```

하나의 브랜치와 PR에는 가능한 한 하나의 목적만 담아 주세요. 큰 기능 변경과 대규모 의존성 업그레이드는 별도 PR로 분리하는 편이 좋습니다.

## 커밋 메시지

커밋과 PR 제목은 **Conventional Commit 접두어는 영어로 유지하고, 접두어 뒤 제목과 설명은 한국어로 작성**합니다.

기본 형식:

```text
<유형>: <한국어 제목>

<필요한 경우 한국어 본문 설명>
```

사용 가능한 유형과 의미:

```text
feat: 새로운 기능
fix: 버그 수정
refactor: 동작 변경 없는 코드 구조 개선
test: 테스트 추가 또는 수정
docs: 문서 변경
chore: 유지보수 작업
build: 빌드 시스템 또는 의존성 변경
ci: GitHub Actions 등 CI 변경
security: 보안 강화 또는 보안 관련 수정
release: 릴리즈 준비
```

좋은 예시:

```text
feat: 앱 잠금 기능 추가
fix: 페어링 성공 후 잘못된 오류 표시 방지
refactor: ADB 연결 상태 처리 단순화
docs: 소프트웨어 업데이트 후 권한 안내 추가
ci: 정식 릴리즈를 main 기준으로 실행
security: 명시적 권한 해제 후 자동 복원 차단
release: v1.4.1 릴리즈 준비
```

사용하지 않는 예시:

```text
feat: add app lock
fix: avoid false pairing error after success
Update README
버그 수정
```

### 작성 원칙

- `feat:`, `fix:` 같은 **유형 접두어만 영어로 사용**합니다.
- 접두어 뒤의 **제목은 한국어를 기본 언어로 사용**합니다.
- 본문이 필요하면 변경 이유, 영향, 주의사항을 **한국어로 작성**합니다.
- 클래스명, API명, 파일명, 명령어, Android·GitHub 고유 용어처럼 번역하면 오히려 의미가 불분명해지는 기술 용어는 영어 표기를 그대로 사용할 수 있습니다.
- 제목은 변경한 파일 목록보다 **무엇을 왜 변경했는지**가 드러나도록 간결하게 작성합니다.
- 여러 변경을 한 커밋에 섞기보다 목적별로 나누는 것을 권장합니다.
- Squash merge를 사용하므로 **PR 제목도 동일한 규칙을 따릅니다.** 최종 `main` 커밋 제목은 한국어로 남아야 합니다.
- Dependabot 등 자동 생성 PR도 병합 전 PR 제목을 가능한 한 이 규칙에 맞게 한국어로 정리합니다.

과거 영어 커밋 메시지는 릴리즈 태그와 서명 이력의 연속성을 보존하기 위해 수정하지 않습니다. 이 규칙은 새로 작성되는 커밋과 PR부터 적용합니다.

## 로컬 검증

소스·빌드 출력·과거 검증 자료의 위치와 보존 기준은 [작업 폴더 안내](docs/WORKSPACE_LAYOUT.md)를 참고해 주세요.

PR을 만들기 전에 최소한 아래 명령이 성공하는지 확인해 주세요.

### Debug APK 빌드

```bash
./gradlew assembleDebug
```

Windows PowerShell 또는 명령 프롬프트에서는:

```powershell
.\gradlew.bat assembleDebug
```

### 단위 테스트

```bash
./gradlew testDebugUnitTest
```

Windows:

```powershell
.\gradlew.bat testDebugUnitTest
```

### Android Lint

```bash
./gradlew lintDebug
```

Windows:

```powershell
.\gradlew.bat lintDebug
```

가능하면 세 검사를 모두 실행한 뒤 PR을 생성해 주세요.

폐기용 계측 환경, API별 필수 테스트, 보고서 보관 및 출시 전 실제 재실행은
[테스트 검증 안내](docs/TEST_VALIDATION.md)를 따릅니다.

## SPAKE2 네이티브 회귀 검사

SPAKE2는 `app/src/main/cpp/UPSTREAM.md`에 기록된 소스를 앱에서 직접 빌드합니다.
JNI 오류 처리에서 context를 해제하지 않으며 Java `destroy()`가 해제를 소유합니다.
NDK 27.1.12297006과 CMake 3.22.1이 필요합니다. 기존 외부 `spake2-android` AAR을
다시 포함하면 중복 클래스나 취약한 바이너리가 들어갈 수 있으므로 제외를 유지합니다.

Android 계측 검사에는 잘못된 길이·곡선점, 정상 교환, 중복 정리 검사가 포함됩니다.
Windows x64에서는 JDK 17과 Zig C/C++ 컴파일러로 같은 Java/JNI 소스를 실행할 수 있습니다.
호스트 검사는 Android APK·Galaxy 기기 검증을 대체하지 않습니다.

```powershell
.\scripts\verify-spake2-native.ps1 -ZigPath '<zig.exe 경로>' -AnnotationJar '<annotation-jvm JAR 경로>'
```

호스트 호환 헤더와 실행 코드는 `app/src/nativeTest/`, 재생성 가능한 출력은
`build/native-spake2-host/`에 있습니다. 실행 확인에는 Zig 0.17.0을 사용했습니다.

난수는 Android/Linux의 `getrandom()`으로 전체 버퍼를 채우고, 실패하면 메시지를
만들지 않습니다. 호스트 회귀 검사에서는 짧은 읽기·중단·부분 획득 후 실패·빈 응답을
주입해 메시지 미생성과 단일 해제를 확인합니다. Windows 호스트는 `BCryptGenRandom`을
사용하며, Linux CI는 `.github/scripts/verify-spake2-native.sh`로 실제 `getrandom()`
경로도 실행합니다. 실패 주입 훅은 Android 산출물에 포함하지 않습니다.

API 30~37 CI는 각 API에서 전체 계측 검사를 한 번 실행하고, JUnit XML로 필수 테스트 실행과
실패·건너뜀·누락 여부를 검증합니다. API 35만 추가 반복하는 단계는 사용하지 않습니다.
PIN 테스트는 새 접근성 노드에서 실제 키보드 포커스를 기다리며, 인증 성공에는 계속
실제 Keystore 서명 검증이 필요합니다. Wi-Fi 검사는 통제된 Android NetworkRequest transport fixture의
비기본 경로와 실제 시스템 조회를 각각 확인하고, 물리적 보조 Wi-Fi 연결을 요구하지
않습니다. 물리 기기의 실제 비기본 Wi-Fi 연결은 별도 확인 범위입니다.

홈의 무선 디버깅 설정 복귀 목표는 Activity 범위 ViewModel의 SavedStateHandle에 보관하고,
앱 잠금 인증이 끝난 뒤 한 번만 소비합니다.
`android:exported=true`인 MainActivity는 Intent extras를 ViewModel 기본값으로 사용하지 않습니다. 회귀 검사는
외부 Intent에 반대 목표를 넣어도 대기 작업이 만들어지지 않고, 이후 앱 안의 요청만 이어지는지 확인합니다.
AppLockAuthenticationInstrumentedTest는 실제
MainActivity와 시스템 설정 왕복, ON_STOP, 실제 PIN 인증을 거쳐 무음·복원 목표를 각각 확인합니다.
Galaxy 전용 설정 적용은 제어된 테스트 의존성으로 기록하며, 실기기 촬영음 검증을 대신하지 않습니다.
CI의 일회성 AVD는 기기·사용자 초기 설정 완료 상태를 명시적으로 준비·확인한 뒤,
개발자 옵션을 켜고 Settings를 열어 해당 Activity 활성화를 확인합니다. 초기 설정 미완료 상태에서는
Settings가 개발자 화면을 즉시 닫으므로 이미지 초기화가 우연히 끝나기를 기다리지 않습니다.
AVD의 Wi-Fi를 켜는 데 그치지 않고 가상 공개 AP인 AndroidWifi에 연결한 뒤,
프레임워크의 실제 연결 상태를 확인하고 전체 테스트를 시작합니다. 호스트·사용자 네트워크는 바꾸지 않습니다.
연결 명령에 root가 필요한 Google APIs AVD는 준비에만 사용하고, 일반 shell UID 복귀를 확인한 뒤 테스트합니다.
구형 Settings는 재개될 때 메뉴 컴포넌트 상태를 갱신합니다. 실제 Settings 화면이 살아 있는 동안
이를 끄면 ADB 연결도 종료될 수 있으므로, 개별 테스트는 이 전송 환경 설정을 바꾸지 않습니다.
API 32 AVD는 Settings의 대형 화면 딥링크 대신 전체 화면 모드로 검사하여 실제 ON_STOP을 거칩니다.
폴더블·분할 화면의 별도 수명주기와 실제 Galaxy 촬영음은 이 CI 조건에 포함되지 않습니다.
무선 디버깅을 켠 직후에는 스위치·mDNS 표시보다 실제 연결 준비가 늦을 수 있습니다.
페어링 코드를 제출한 뒤에도 연결용 서비스 탐색은 인증이 끝나고 설정 적용을 시작할 때까지 유지합니다.
저장된 포트를 사용할 수 없으면 2초 간격으로 최대 5회 검색합니다. API 33 이상은 2·4번째에 Wi-Fi를 지정하고,
API 37 이상은 3번째에 서비스 정보 갱신 콜백을 사용합니다. 나머지 시도는 기본 탐색을 사용합니다.
API 34 이상에서는 반환된 주소 목록에서 현재 기기 주소를 찾습니다. 실제 연결은 루프백과 기존 인증 검사를 거칩니다.
진단의 START_TIMEOUT은 검색 시작 콜백 누락, NO_SERVICE는 시작 이후 서비스 미발견을 뜻합니다.
인증 거부·취소·권한 거부·정리 중인 작업은 즉시 중단합니다. 전체 작업의 공통 제한 시간은 두지 않습니다.
페어링 인증 12초, 설정 단계 개별 검색 7초, 재적용·복원 검색 4초, 연결 8초의 개별 제한을 유지합니다.
페어링·재시도, 홈·설정·타일의 변경, 권한 해제 요청이 겹치면 새 요청을 대기열에 넣지 않습니다.
연동된 권한을 재사용할 때도 현재 요청의 인증과 목표값을 확인하고, 변경 직전 권한을 다시 확인합니다.
후원 안내는 실제 무음 적용 성공 뒤 최초 한 번만 표시합니다. 홈·설정의 완료/오류 안내,
첫 실행 안내와 앱 잠금을 먼저 처리하며, 복원 성공은 미표시 안내를 취소합니다.
표시 이력은 별도 환경설정 키에 보관하고, 후원 링크는 사용자가 버튼을 누른 경우에만 엽니다.
무선 디버깅 observer 테스트는 실제 Wi-Fi 연결과 비활성 상태를 안정화한 뒤 승인을 준비합니다.
OS가 준비 중 활성화를 다시 끈 경우에만 같은 준비 제한 시간 안에서 최대 세 번 활성화하며,
실제 설정·승인 확인과 ON_RESUME 없이 갱신되는 본 검증의 조건은 유지합니다.

CodeQL은 Java/Kotlin과 C/C++를 각각 캐시 없는 수동 빌드로 추출·분석합니다.
기존 Java/Kotlin 분석 식별자를 유지하고, 두 언어 분석이 모두 성공해야 기존 필수
`CodeQL Java/Kotlin` 검사가 통과합니다. NDK 컴파일도 실제 분석 대상에 포함됩니다.

## 테스트 추가 원칙

버그를 수정하거나 핵심 로직을 변경할 때는 재현 가능한 경우 단위 테스트를 함께 추가해 주세요.

특히 다음 영역은 회귀 테스트의 우선순위가 높습니다.

- ADB 명령 및 셸 출력 파싱
- CSC 설정값 판정과 명령 생성
- Wireless Debugging 페어링 상태 처리
- 로컬 ADB 주소 및 IPv4/IPv6 판별
- 재부팅 또는 앱 업데이트 후 설정 복원 조건
- 입력값 및 오류 경계조건
- 앱 잠금의 실제 Keystore 인증 요구, 시스템 PIN 인증, 취소 및 키 무효화 후 복구

Android 프레임워크와 분리 가능한 로직은 가능한 한 순수 Kotlin 형태로 유지하면 빠르고 안정적인 단위 테스트를 만들기 쉽습니다.

## 실기기 테스트

일반 에뮬레이터만으로는 Samsung CSC 동작, Wireless Debugging 페어링, Quick Settings 타일, 재부팅 후 복원 등을 완전히 검증할 수 없습니다.

관련 코드를 변경했다면 가능한 범위에서 Samsung Galaxy 실기기로 다음 항목을 확인해 주세요.

- 무선 디버깅 페어링 성공 여부
- 셔터음 설정 적용 및 해제
- 벨소리 / 진동 / 무음 모드 연계
- Quick Settings 타일 동작
- 기기 재부팅 후 설정 복원
- 앱 업데이트 후 기존 설정 유지 또는 복원

실기기 테스트 결과를 공유할 때는 다음 정보를 적어 주세요.

- Galaxy 기기명
- 모델 번호
- Android 버전
- One UI 버전
- Android 보안 패치 수준
- Shutter Sound Zero 버전
- 테스트한 기능과 결과

## Pull Request 절차

1. 최신 `main`에서 작업 브랜치를 만듭니다.
2. 필요한 코드와 테스트를 변경합니다.
3. 로컬에서 Build, Unit Test, Lint를 확인합니다.
4. 변경 목적과 테스트 결과를 PR 템플릿에 작성합니다.
5. PR 제목을 `<유형>: <한국어 제목>` 형식으로 작성합니다.
6. PR을 생성합니다.
7. GitHub Actions의 필수 검사를 모두 통과시킵니다.
8. 검토가 끝나면 Squash merge를 권장합니다.
9. 병합된 작업 브랜치는 더 이상 필요하지 않으면 삭제합니다.

현재 `main` 병합 전 필수 자동 검사는 다음과 같습니다.

- **Build, Test & Lint**
  - Debug APK 빌드
  - Unit Test
  - Android Lint
  - Debug APK Artifact 업로드
- **CodeQL Java/Kotlin**
  - Java/Kotlin 및 C/C++ 보안 정적 분석의 성공을 함께 확인
- **Dependency Review**
  - 변경된 의존성의 알려진 높은 위험도 취약점 검사
- **Dependency Submission**
  - Gradle이 실제 해석한 직접·전이 의존성 그래프 생성
  - 읽기 권한의 분석 workflow와 코드 실행 없는 제출 workflow를 분리하여 외부 PR의 결과도 제출

GitHub main 규칙은 CodeQL의 높은 위험도 이상 보안 경고와 오류가 있는 변경의 병합을 차단합니다. 실제 시스템 PIN 검사는 새 에뮬레이터에서만 일시적인 화면 잠금을 설정하고 검사 후 해제합니다. 기존 화면 잠금이 있거나 실사용 기기이면 이 검사를 실행하지 않습니다.

필수 체크가 실패했다면 우회해서 병합하기보다 원인을 먼저 해결해 주세요.

## 의존성 업데이트

Gradle 및 GitHub Actions 의존성은 Dependabot이 주기적으로 업데이트 PR을 생성합니다.

- minor / patch 업데이트는 가능한 경우 묶어서 검토합니다.
- major 업데이트는 개별적으로 검토하는 것을 원칙으로 합니다.
- AGP, Kotlin, Compose, AndroidX, libadb, BouncyCastle, Conscrypt 등 핵심 의존성은 자동 병합하지 않습니다.
- 의존성 업데이트 후에도 Build, Unit Test, Lint, CodeQL과 필요한 실기기 테스트를 확인해 주세요.

## 보안 관련 변경

다음 영역을 변경하는 PR은 특히 신중하게 검토해 주세요.

- Wireless Debugging / ADB 페어링 흐름
- RSA 키 생성, 저장, 사용
- 로컬 네트워크 접근
- Android exported component
- 시스템 설정 변경 권한과 명령
- 부팅 및 앱 업데이트 Receiver
- release signing 구성
- GitHub Actions Secrets 처리

보안 취약점 신고 절차는 [`SECURITY.md`](SECURITY.md)를 따릅니다.

## 릴리스

공식 릴리스는 프로젝트 유지관리자가 진행합니다.

현재 릴리스 흐름은 다음과 같습니다.

1. `versionName`과 `versionCode` 변경
2. PR 생성 및 필수 CI 통과
3. `main` 병합
4. 동일한 `main` 커밋의 전체 CI·Scorecard·의존성 제출을 확인하고 Signed Release Preflight 실행
5. 검증된 `main` 커밋에 `vX.Y.Z` 태그 생성
6. `Android Release` workflow에서 서명된 APK 빌드 및 서명 검증
7. GitHub Release 자동 생성

자세한 내용은 [`docs/RELEASE_AUTOMATION.md`](docs/RELEASE_AUTOMATION.md)를 참고해 주세요.

Release keystore, keystore 비밀번호, key alias 비밀번호, GitHub Actions Secret 값은 저장소나 PR에 절대 커밋하지 마세요.

## 라이선스

기여한 코드는 프로젝트와 동일하게 GNU General Public License v3.0 조건에 따라 배포됩니다. PR을 제출하면 해당 라이선스 조건으로 기여 내용을 배포하는 데 동의하는 것으로 간주합니다.

감사합니다.
