# Wrist HAR

워치의 3축 가속도로 현재 **자세와 이동**을 함께 추정하고, 앉기·일어서기 등 **전환 시각**을 별도로 기록하는 Android / Wear OS 예제.

한 대의 워치에서 독립 실행하거나, 페어링된 폰으로 손목 표본을 전달해 같은 추론 코드를 실행할 수 있음. 별도 센서 공급자가 있는 앱에는 [SDK 연동 가이드](docs/Integration.md)의 입력 함수만 연결함.

## 1.2.0 · 입력이 잠시 끊겼을 때

폰에서는 순서가 뒤바뀐 표본만 최대 2.5초 대기함. 실제 공백은 장기 이력의 빈 자리로 남기고, 최근 1분의 기존 판정은 화면에서 시간에 따라 사라짐. 새 입력이 모이는 동안 조건을 만족한 직전 자세는 최대 10초간 **추정**으로만 표시함.

[복구 규칙과 검증 결과](docs/Continuity.md) · [이전 자세 표시 규칙](docs/Carry.md) · [공백 중 예시 화면](docs/figures/phone-gap.png)

SDK와 상태 모델을 함께 업데이트해야 함. 상태 ONNX를 직접 사용하는 경우 새 입력 `history_mask`의 형상은 `[1,47,1]`임. [입력 규격](docs/Architecture.md) 참조.

![화면을 펼친 폰의 상태, 타임라인, 확률과 가속도](docs/figures/expanded-example.png)

*UI 테스트용 합성 화면. 주황색 원은 추가 검출기 실행, 흰 삼각형은 최종 전환 후보를 나타냄. 화면의 확률과 시간은 예시임.*

## 먼저 실행하기

| 목적 | 실행 방법 | 확인 항목 |
|---|---|---|
| 모델과 SDK 결과 비교 | 저장소 루트에서 `./gradlew :validation:verifyStream` | 합성 입력 71개 창, 추가 검출 41회, 전환 6건과 필터 판정 |
| 센서 없이 화면 확인 | 폰 또는 워치의 **예시 재생** 선택 | 3분짜리 합성 입력을 실시간 속도로 재생 |
| 워치 단독 실행 | 워치에서 **실시간 시작** 선택 후 착용 | 처음 50개 표본을 모은 뒤 25개 표본마다 갱신 |
| 워치와 폰 병행 | 두 앱에서 **실시간 시작** 선택 | 워치는 직접 계산, 폰은 워치에서 보낸 가속도로 독립 계산 |
| 기존 앱에 통합 | [모듈 또는 AAR 연결](docs/Integration.md) | 서비스의 센서 콜백과 SDK 사이의 시간·단위 계약 확인 |

### 개발 환경

JDK 17 또는 21, Android SDK 35, Gradle Wrapper 8.9 사용. `ANDROID_HOME` 또는 로컬 `local.properties`로 SDK 경로 지정. Android 9(API 28) 이상, 워치와 폰 사이의 전송에는 페어링된 Wear OS 기기와 Google Play 서비스 필요. 첫 빌드에서는 의존성 다운로드가 필요함. Windows에서는 `./gradlew`를 `.\\gradlew.bat`로 대체함.

~~~sh
./gradlew :validation:verifyStream :har-sdk:assembleRelease
./gradlew :app:assembleWearDebug :app:assemblePhoneDebug
./gradlew :app:testPhoneDebugUnitTest :app:testWearDebugUnitTest
~~~

기기 두 대에 설치하는 경우 각 ADB 대상 식별자를 지정함. 워치와 폰은 동일한 서명과 애플리케이션 ID를 사용해야 함.

~~~sh
adb -s WATCH_SERIAL install -r samples/app/build/outputs/apk/wear/debug/app-wear-debug.apk
adb -s PHONE_SERIAL install -r samples/app/build/outputs/apk/phone/debug/app-phone-debug.apk
~~~

| 워치 | 폰 |
|---|---|
| ![원형 워치](docs/figures/watch-example.png) | [세로 화면 전체 보기](docs/figures/phone-example.png) |

사용자가 방금 본 구간을 확인할 때 **판정 맞음**을 누르거나 원하는 상태·동작을 한 번 선택함. **기록 중지**를 누르면 해당 기기에서 수집 및 추론 종료. 폰이 꺼져도 워치의 자체 판정은 계속되므로 워치에서도 직접 종료함. 앱은 사용자가 시작하는 포그라운드 서비스 예제이며 재부팅 후 자동 실행하지 않음.

## 모델 구성

![항상 실행하는 FCN과 조건부 TCN](docs/figures/conditional-g.png)

상태 모델은 최근 5초 파형과 최대 122.5초 통계를 사용함. 5초 창 양끝의 평균 가속도 벡터 차이가 0.24651 g 이상일 때 별도의 전환 모델을 실행함. 전환 검출 결과는 기록에 추가되며 이미 확정한 상태를 덮어쓰지 않음. 배포 그래프 두 개의 학습 파라미터는 총 108,034개임.

| 경로 | 용도 |
|---|---|
| [har-sdk](har-sdk/src/main/java/dev/wristhar/sdk/WristRecognizer.java) | 앱과 분리한 스트리밍 추론, 전처리, 필터와 이벤트 |
| [models](models/model_config.json) | 모델 두 개의 입출력 형상, 정규화된 모델 식별 정보, 기준값과 체크섬 |
| [samples/app](samples/app/src/main/java/dev/wristhar/demo/CaptureService.java) | 두 기기가 공유하는 수집 서비스와 화면 |
| [검증 자료](validation/README.md) | Python 및 Java 재생 검사, 재현 명령과 오차 |
| [구조도와 모델 명세](docs/Architecture.md) | 입력 특징, 시계열 이력, 전환 조건과 출력 |
| [평가 결과](docs/Evaluation.md) | 시험 기준과 적용 한계 |
| [이식 가이드](docs/Integration.md) | 입력 변환, 앱 수명 주기, AAR와 장애 처리 |
| [실기기 검증](docs/Device-Checks.md) | 기기별 기록 추출, 비교, 지연·전력 측정 절차 |

## 사용 범위

연구용 실행 예제임. 손목 움직임만으로 작업 목적이나 휴식 여부를 확정할 수 없음. 제자리 서기·눕기·차량 이동에는 추가 검증이 필요함. 사용자가 응답하지 않은 전환을 오답으로 간주하지 않음. 학습된 가중치와 코드의 사용 범위는 [권리 안내](LICENSE.md) 참조.
