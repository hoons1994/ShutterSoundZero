# Release 자동화 설정

Shutter Sound Zero는 `vX.Y.Z` 형식의 Git 태그가 `main` 브랜치의 커밋에 생성되면 GitHub Actions에서 서명된 Release APK를 자동으로 빌드하고 GitHub Release에 업로드하도록 구성합니다.

## 동작 흐름

1. `app/build.gradle.kts`의 `versionName`과 `versionCode`를 새 버전에 맞게 변경합니다. 해당 버전의 릴리스 노트를 작성한 뒤 [릴리스 문서 검사](#릴리스-문서-검사)를 실행합니다.
2. 변경 사항을 PR로 병합하고 해당 커밋의 Android CI, CodeQL, Scorecard, 의존성 생성·제출 검사가 통과했는지 확인합니다.
3. 병합된 `main` 커밋에 `vX.Y.Z` 형식의 태그를 생성합니다.
4. `Android Release` workflow가 배포 대상 커밋의 검사를 확인하고, `release-signing` Environment 보호 규칙을 통과한 뒤 실행됩니다.
5. 태그와 `versionName`의 일치 여부를 확인합니다.
6. Release keystore를 GitHub Actions Secret에서 제한된 파일 권한으로 복원합니다.
7. `assembleRelease`로 서명된 APK를 빌드한 뒤 임시 keystore 파일을 삭제합니다.
8. `apksigner`로 APK 자체의 서명 유효성을 검증합니다.
9. 새 APK의 서명 인증서 SHA-256 지문이 저장소에 고정된 공개 지문과 일치하는지 확인합니다.
10. APK provenance attestation을 생성하고 다시 검증합니다.
11. APK, SHA-256 체크섬, Sigstore attestation bundle을 GitHub Release에 업로드합니다.

태그가 `main`에 포함되지 않은 커밋을 가리키거나, 태그 버전과 앱의 `versionName`이 다르거나, 새 APK의 서명 인증서가 `.github/release-signing-certificate.sha256`과 다르면 릴리즈는 중단됩니다.

수동 Signed Release Preflight도 `main`에서만 실행되며 같은 `release-signing` Environment와 고정 인증서 지문 검사를 사용합니다. 따라서 잘못된 keystore가 등록되었거나 서명 키가 의도치 않게 바뀐 경우 실제 GitHub Release를 만들기 전에 탐지할 수 있습니다.

## 릴리스 문서 검사

릴리스 PR을 올리기 전에 저장소 루트에서 실행합니다.

```bash
node .github/scripts/verify-release-docs.mjs
```

- 한·영·일 README의 소개 문단에 표시된 가이드 버전과 릴리스 노트 링크를 비교합니다. 한국어 README의 버전 배지도 같은 가이드 버전을 표시해야 합니다.
- 세 README의 APK 다운로드 링크와 한국어 버전 배지는 GitHub의 `releases/latest`를 가리킵니다. 이 주소는 이미 공개된 최신 릴리스로 연결됩니다.
- 이번 배포 대상은 `app/build.gradle.kts`의 `versionName`으로 정합니다. 해당 버전의 `.github/release-notes/vX.Y.Z.md`에서 제목의 버전과 아래 작성 형식을 검사합니다. README 가이드 버전은 앱의 배포 대상과 독립적으로 관리합니다.

문서 검사는 로컬 파일을 읽어 링크 주소를 검사하므로 태그를 만들기 전에도 실행할 수 있습니다. 기존 `Verify release source CI`에서도 같은 문서 검사를 실행합니다.

### 릴리스 노트 작성 형식

- 첫 줄은 파일명과 일치하는 `# vX.Y.Z`로 씁니다. 요약이 있으면 제목 아래에 일반 문단 하나로 적습니다.
- 변경 내용은 `## 주요 변경 사항` 아래에 `-` 목록으로 씁니다. 주제별로 묶을 때는 `###` 제목을 사용합니다.
- 설치 전 꼭 확인할 내용은 주요 변경 사항 앞의 `## 설치 전 필독`에 적습니다. 나머지 안내는 주요 변경 사항 뒤에 `## 사용 안내`, `## 업데이트 안내`, `## 검증` 순으로 배치하고, 내용이 있는 절만 넣습니다.
- 버전 제목 아래와 각 절 제목 앞뒤에 빈 줄을 한 줄씩 둡니다. 검증을 기록할 때는 확인한 기기나 환경, 확인한 동작과 검증 범위를 적습니다.

#### 릴리스 노트 복사용 예시

아래 블록을 복사해 `.github/release-notes/vX.Y.Z.md`에 저장합니다. 파일명과 첫 줄의 `vX.Y.Z`는 `versionName` 앞에 `v`를 붙인 값으로 바꾸고, 안내 문장은 이번 릴리스 내용으로 교체합니다.

- **필수 항목**은 버전 제목과 `## 주요 변경 사항` 아래의 `-` 항목 한 개 이상입니다.
- **선택 항목**은 요약, `###` 하위 제목, 설치 전 필독, 사용 안내, 업데이트 안내, 검증입니다. 해당 내용이 있는 항목만 남깁니다.

```markdown
# vX.Y.Z

이번 릴리스의 핵심을 한 문단으로 요약합니다.

## 설치 전 필독

- 설치 전에 꼭 확인하거나 조치할 내용을 적습니다.

## 주요 변경 사항

- 새 기능이나 개선·수정 내용을 적습니다.

### 변경 주제

- 같은 주제의 변경 사항을 묶어서 적습니다.

## 사용 안내

- 달라진 사용법이나 확인할 설정을 적습니다.

## 업데이트 안내

- 기존 사용자의 업데이트 방법과 적용 조건을 적습니다.

## 검증

- 확인한 기기나 환경, 확인한 동작과 검증 범위를 적습니다.
```

## 배포 대상 커밋의 자동 검사

서명 Secret에 접근하기 전에 `Verify release source CI`가 실행됩니다. 다음 결과가 **동일한 main 커밋**에서 모두 성공해야 합니다.

- Android CI: JVM·Debug/Release 빌드·Lint와 Android 11~17 / API 30~37의 모든 계측 검사
- CodeQL Java/Kotlin 분석
- OpenSSF Scorecard와 문서화된 과거 예외만 허용하는 SAST 이력 검사
- Dependency Submission의 의존성 그래프 생성
- Publish Dependency Graph의 실제 GitHub 의존성 제출

검사가 아직 진행 중이거나 실패·취소되었거나 필수 작업이 건너뛰어졌으면 서명·배포를 중단합니다. 문서만 변경한 커밋처럼 Android 검사가 생략된 경우에는 main의 해당 커밋에서 Android CI를 수동 실행하여 전체 검사를 완료하세요. main이 실행 도중 다른 커밋으로 이동하면 대상 커밋을 다시 확인한 뒤 workflow를 재실행해야 합니다.

---

## 최초 1회: `release-signing` Environment 보호

저장소에서 다음 메뉴로 이동합니다.

`Settings` → `Environments` → `New environment`

Environment 이름은 workflow와 정확히 동일하게 다음과 같이 지정합니다.

```text
release-signing
```

권장 보호 설정:

- **Deployment branches and tags**: `Selected branches and tags`로 제한
- `main` 브랜치와 실제 릴리스에 사용하는 `v*.*.*` 태그만 허용
- 계정/요금제에서 지원한다면 **Required reviewers**를 활성화하여 서명 작업 전 승인을 요구
- 임의 브랜치에서 이 Environment를 사용할 수 없도록 제한

`Android Release` workflow의 `preflight`와 `release` job은 모두 이 Environment를 명시적으로 요구합니다. 따라서 Environment 보호 규칙이 설정되어 있으면 runner가 시작되고 서명 Secret에 접근하기 전에 해당 규칙을 통과해야 합니다.

> Environment를 만들기만 하고 보호 규칙을 설정하지 않으면 승인 게이트 효과가 없습니다. 릴리스 전에 반드시 위 제한을 확인하세요.

---

## 최초 1회: GitHub Actions Secrets 등록

현재 workflow는 아래 이름의 `release-signing` Environment Secret 4개를 사용합니다. 서명 비밀의 사용 범위를 릴리스 job으로 제한하기 위해 같은 이름의 Repository Secret 복사본은 두지 않습니다.

필요한 Secret은 아래 4개입니다.

| Secret | 내용 |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | `release.jks` 파일을 Base64로 인코딩한 전체 문자열 |
| `RELEASE_STORE_PASSWORD` | keystore 비밀번호 |
| `RELEASE_KEY_ALIAS` | 서명 키 alias |
| `RELEASE_KEY_PASSWORD` | 서명 키 비밀번호 |

Environment Secret 등록 메뉴:

`Settings` → `Environments` → `release-signing` → `Environment secrets`

Environment Secret은 `release-signing` Environment를 사용하는 job에서만 사용할 수 있습니다. Repository Secret에 같은 값을 중복 등록하지 마세요.

> `release.jks` 파일이나 비밀번호를 저장소에 커밋하지 마세요. Secret 값도 Issue, PR, 문서 또는 채팅에 공유하지 않는 것을 권장합니다.

### Windows PowerShell에서 keystore를 Base64로 변환

`release.jks`가 있는 폴더에서 다음 명령을 실행합니다.

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("release.jks")) | Set-Content -NoNewline "release.jks.base64"
```

생성된 `release.jks.base64` 파일의 전체 내용을 `RELEASE_KEYSTORE_BASE64` Secret에 등록합니다.

등록이 끝나면 로컬의 `release.jks.base64` 파일은 삭제해도 됩니다.

---

## 릴리스 전 Signed Release Preflight

실제 태그를 만들기 전에 다음 순서로 수동 preflight를 실행합니다.

`Actions` → `Android Release` → `Run workflow` → branch `main`

Preflight는 실제 GitHub Release를 만들지 않고 다음을 검증합니다.

- `release-signing` Environment 보호 규칙
- 동일한 main 커밋의 전체 자동 검사와 의존성 제출
- 서명 Secret 4개 복원
- signed release APK 빌드
- `apksigner` 서명 검증
- 저장소에 고정된 signer 인증서 SHA-256 지문
- provenance 생성 및 검증

Preflight가 성공한 뒤에만 새 버전 태그를 생성하는 것을 권장합니다.

---

## 새 버전 릴리즈 예시

예를 들어 `1.3.0`을 릴리즈할 경우:

### 1. 앱 버전과 릴리스 노트 준비

`app/build.gradle.kts`:

```kotlin
versionCode = 130
versionName = "1.3.0"
```

같은 버전의 `.github/release-notes/v1.3.0.md`를 [복사용 예시](#릴리스-노트-복사용-예시)에 맞춰 작성하고 [릴리스 문서 검사](#릴리스-문서-검사)를 실행합니다.

### 2. PR 생성 및 병합

일반 개발과 동일하게 브랜치에서 버전을 변경하고 PR을 만든 뒤 `Build, Test & Lint`가 통과한 후 `main`에 병합합니다.

### 3. Signed Release Preflight

`main`에서 `Android Release` workflow를 수동 실행하고 preflight가 성공하는지 확인합니다.

### 4. 태그 생성

병합된 최신 `main`에서:

```bash
git checkout main
git pull
git tag v1.3.0
git push origin v1.3.0
```

태그가 push되면 `Android Release`가 자동 실행됩니다. `release-signing` Environment에 승인 규칙이 있다면 승인 후 빌드가 시작됩니다.

### 5. 생성 결과

성공하면 GitHub Release에 다음 파일이 생성됩니다.

```text
ShutterSoundZero-v1.3.0.apk
ShutterSoundZero-v1.3.0.apk.sha256
ShutterSoundZero-v1.3.0.apk.sigstore.json
```

Release notes는 태그와 같은 이름의 `.github/release-notes/vX.Y.Z.md` 파일을 사용합니다. 파일이 없거나 비어 있으면 릴리스는 중단됩니다.

---

## 서명 인증서 고정 검사

`verify-release-signer.sh`는 새로 빌드한 APK에서 `apksigner --print-certs`로 첫 번째 signer의 SHA-256 인증서 지문을 추출한 뒤 `.github/release-signing-certificate.sha256`에 고정된 공개 지문과 비교합니다.

고정 지문 파일이 없거나 형식이 잘못되었거나 APK 인증서 지문을 추출할 수 없거나 지문이 다르면 fail-closed 방식으로 릴리스를 중단합니다. 이 지문은 새 패키지 `io.github.hoons1994.shuttersoundzero`의 공개 인증서 기준이며, 유출된 이전 키의 지문으로 되돌리면 안 됩니다.

이 검사는 keystore 비밀번호나 개인키를 외부에 공개하지 않습니다. 비교되는 인증서 SHA-256 지문은 APK에 포함된 공개 인증서에서 계산되는 값입니다.

---

## 실패 시 확인할 항목

- `release-signing` Environment가 존재하고 보호 규칙이 의도대로 설정되어 있는지
- GitHub Actions Secret 4개가 모두 등록되어 있는지
- `release.jks`가 `.github/release-signing-certificate.sha256`에 고정된 새 서명 키인지
- Git 태그 `vX.Y.Z`와 `versionName`이 일치하는지
- 태그가 `main`에 포함된 커밋을 가리키는지
- Android SDK 또는 Gradle 빌드가 정상인지

버전 1.5.4부터는 유출된 이전 키와 신뢰를 분리하기 위해 새 패키지 ID와 새 signing key를 사용합니다. 기존 앱 위에 업데이트되지 않으며 사용자는 이전 앱을 삭제하고 새 앱에서 기기 연동을 다시 진행해야 합니다.
