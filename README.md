# SOOP Downloader

SOOP에서 다운로드를 허용한 VOD·다시보기와 개별 캐치·캐치스토리 링크를 Android 기기에 저장합니다. 다운로드 서버 없이 기기에서 직접 처리합니다.

## 사용

1. VOD를 처음 저장할 때 로그인이 필요하면 앱의 **SOOP 계정 → 로그인**에서 해당 영상의 다운로드 권한이 있는 SOOP 계정으로 로그인합니다. 같은 메뉴에서 앱의 로그인 정보를 지울 수 있습니다.
2. SOOP의 공유 메뉴에서 **SOOP Downloader**를 선택하거나 앱에서 주소를 붙여 넣고 **다운로드**를 누릅니다. `vod.sooplive.com/player/영상번호`와 `m.sooplive.co.kr/video/영상번호` 형식 및 두 도메인의 `.com`·`.co.kr` 주소를 지원합니다. 공유하면 백그라운드에서 다운로드가 시작됩니다.
3. 완료한 MP4는 **Movies/SOOP Downloader**, 갤러리, 앱의 저장 기록에서 확인합니다. 권한이 없거나 저장에 실패한 경우 앱 화면에 사유가 표시됩니다.

진행 알림·현재 영상만 취소·중복 다운로드 억제·설정한 수만큼 동시 처리를 지원합니다. 현재 영상을 취소하면 대기 중인 다음 영상이 이어서 시작됩니다. 이전 알림의 취소 버튼은 다음 영상에 영향을 주지 않습니다. 알림 권한을 거부해도 앱 화면에서 진행 상태를 확인할 수 있습니다. 프로세스가 종료되어 중단된 작업은 앱에서 주소를 다시 제출할 수 있습니다.

## 동시 다운로드 설정

앱의 **동시 다운로드 수** 버튼에서 1 이상의 원하는 정수를 직접 입력합니다. 기본값은 5이며 6·10 등 5개를 넘는 값도 설정할 수 있습니다. 설정은 재실행 후에도 유지됩니다. 수를 늘리면 대기 영상을 즉시 추가로 시작하고, 줄이면 진행 중인 영상은 유지하면서 이후 시작 수를 제한합니다. 진행·대기 목록과 영상별 알림에서 각각 취소할 수 있습니다.

## 화질과 지원 범위

- 일반 VOD는 SOOP 공식 다운로드 메뉴와 같은 권한 확인을 거칩니다. 서버가 허용한 구간과 화질 중 가장 높은 화질을 요청해 구간 순서대로 한 MP4에 저장합니다. 로그인 쿠키는 공식 다운로드 권한 API에만 전송합니다. 다운로드가 거부되거나 중간에 권한이 만료되면 임시 파일을 정리합니다.
- 캐치는 API가 제공하는 화질 후보와 HLS master를 확인하고 해상도, 프레임률, 비트레이트 순으로 선택합니다. 동률이면 원본 표시 후보를 우선합니다.
- HLS fMP4/TS와 직접 MP4를 내려받아 재인코딩 없이 MP4로 저장합니다. 선택한 최고 화질이 실패하면 낮은 화질로 자동 변경하지 않습니다.
- 캐치스토리는 SOOP가 선택한 개별 캐치를 저장합니다. 별도 시청 권한이 필요한 캐치, 암호화 영상, 라이브, 타임라인 불연속, 분리 오디오 rendition 등 현재 처리하지 못하는 형식은 오류로 안내합니다.
- Android 10(API29) 이상. 패키지: `com.shaterguy.soopdownloader`.

## 검증

단위 테스트는 링크 정규화, 다운로드 권한, 구간 순서, 화질과 타임라인을 검사합니다. Android 테스트는 테스트용으로 만든 영상으로 공유·붙여넣기부터 MediaStore 게시와 오디오·비디오 트랙까지 확인합니다. 아래 명령은 캐치·캐치스토리 회귀 테스트도 자체 생성 영상으로 실행합니다. 기존 라이브 캐치 검증은 다운로드 권한이 확인된 경우에만 마지막 명령의 옵션을 빼고 실행합니다.

```sh
./gradlew build lintRelease assembleDebugAndroidTest
./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.ownedCatchFixture=true
```

## 정식 릴리즈와 업데이트

모든 완료된 업데이트는 정식 릴리즈로 제공합니다. 고정 패키지와 동일 영구 서명을 유지하고 `versionName`·`versionCode`를 증가시킵니다. 최초 서명 설정은 [RELEASE_SETUP.md](RELEASE_SETUP.md), 이후 작업 규칙은 [AGENTS.md](AGENTS.md)를 따릅니다.

정식 버전 **1.3.0**: [APK 다운로드](https://github.com/shaterguy/soop-downloader-android/releases/download/v1.3.0/soop-downloader-android-v1.3.0.apk) · [릴리즈](https://github.com/shaterguy/soop-downloader-android/releases/tag/v1.3.0).

영구 RSA4096 서명키는 CI에서 생성했고, 암호화 키와 공개 인증서를 `signing/`에 보관합니다. 서명 암호는 저장소 Actions Secret에 유지합니다. 인증서 SHA256은 `9149386260014a262edd345f726dbc9443e434757a2ff1ab494424fbbf872cb4`입니다. 이후 업데이트도 동일 서명으로 설치 호환성을 유지합니다.

정식 릴리즈 파이프라인은 단위 테스트·lint·Android 15 실제 다운로드·APK v3 서명·인증서 지문·패키지와 직전 정식판 업데이트 계보를 검증합니다.
