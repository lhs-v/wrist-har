# 앱에 연결하기

[처음으로](../README.md) · [모델 명세](Architecture.md) · [실기기 검증](Device-Checks.md)

## 1. 의존성 연결

**모듈 방식**이 가장 간단함. 이 저장소의 `har-sdk/`와 `models/`를 나란히 유지함. 예를 들어 앱 루트 아래 `vendor/wrist-har/`에 두 경로를 배치한 경우 다음을 사용함. 샘플의 UI나 Wear OS 전송 라이브러리는 SDK 의존성에 포함되지 않음.

~~~groovy
include ':har-sdk'
project(':har-sdk').projectDir = file('vendor/wrist-har/har-sdk')
~~~

~~~groovy
dependencies {
    implementation project(':har-sdk')
}
~~~

**AAR 방식**은 `./gradlew :har-sdk:assembleRelease`로 생성된 `har-sdk/build/outputs/aar/har-sdk-release.aar`를 대상 앱의 `libs/`에 복사함. 두 ONNX 파일은 AAR의 assets에 포함됨. 파일 의존성에는 런타임이 자동으로 전달되지 않으므로 동일 버전을 직접 추가함.

~~~groovy
dependencies {
    implementation files('libs/har-sdk-release.aar')
    implementation 'com.microsoft.onnxruntime:onnxruntime-android:1.29.0'
}
~~~

두 방식 중 하나만 사용함. Java 17, compileSdk 35, minSdk 28 기준. 모델 파일명 충돌을 확인하고 최종 APK에 필요한 기기 ABI의 ONNX Runtime 네이티브 라이브러리가 포함되는지 확인함. 샘플은 런타임의 원격 통계 초기화 구성요소를 [앱 매니페스트](../samples/app/src/main/AndroidManifest.xml)에서 제외함. 통합 환경에서도 매니페스트 병합 결과를 확인함.

## 2. 센서 콜백 연결

모델은 시작할 때 한 번 생성함. 표본 수신, 착용 변경, 초기화, 종료는 모두 같은 직렬 작업 스레드에서 순서대로 수행함. SDK에는 화면, 서비스, 권한 요청 코드가 없음.

~~~java
import android.content.Context;
import dev.wristhar.sdk.AndroidModels;
import dev.wristhar.sdk.WristRecognizer;
import java.util.function.Consumer;

final class Session implements AutoCloseable {
    private final WristRecognizer engine;
    private final Consumer<WristRecognizer.Result> output;

    Session(Context app, Consumer<WristRecognizer.Result> output) throws Exception {
        engine = AndroidModels.open(app);
        this.output = output;
    }

    void onSample(long sensorNs, float x, float y, float z) {
        WristRecognizer.Result r = engine.addSample(sensorNs, x, y, z);
        if (r != null) output.accept(r);
    }

    void onWear(Boolean onBody) { engine.setWorn(onBody); }
    void onTemporaryInterruption() { engine.interrupt(); }
    void onDisconnect() { engine.reset(); }
    @Override public void close() { engine.close(); }
}
~~~

앱 예제에서는 [서비스](../samples/app/src/main/java/dev/wristhar/demo/CaptureService.java)가 단일 작업 스레드와 최대 256개 대기 작업을 관리함. 직접 센서를 읽는 경우 [워치 입력부](../samples/app/src/wear/java/dev/wristhar/demo/LiveSource.java)를 참조함. 기존 서비스가 표본을 제공하면 [입력 인터페이스](../samples/app/src/main/java/dev/wristhar/demo/SourceSink.java)를 구현하거나 위 코드에 직접 전달함. 같은 스트림에 물리 센서와 중계 표본을 섞지 않음.

## 3. 입력 계약

| 항목 | 전달 기준 |
|---|---|
| 센서 | 손목 장치의 중력 포함 3축 가속도. 정지 시 벡터 길이가 약 9.81 m/s²인지 확인 |
| 단위 및 좌표 | m/s², 기기 고유 XYZ 축. g 단위라면 각 축에 9.80665를 곱함. 사전 중력 제거·월드 좌표 회전·화면 방향 회전은 생략 |
| 시간 | 표본이 관측된 단조 증가 시각(ns). 일괄 수신해도 각 표본의 원래 시각을 보존함. 도착 시각과 달력 시각은 별도 보관 |
| 주기 | 목표 10 Hz. 100 ms 격자를 첫 표본에 고정하고 사이값은 선형 보간. 고주파 입력의 대역 제한이나 시간 가중 평균이 필요하면 상위 단계에서 적용 후 10 Hz 입력 |
| 착용 | true, false, null(미확인). 미착용이면 이력을 초기화하고 계산 중단. 미확인은 계산할 수 있지만 상태와 구분해 보관 |
| 세션 | 한 기기·한 사용자·한 시간축마다 별도 인스턴스. 연결 세대가 바뀌거나 시간축이 재시작되면 먼저 reset 호출 |
| 중복·역순 | 마지막 표본보다 늦지 않은 시각은 건너뜀. 순서 복원이 필요한 입력은 SDK 앞에서 제한된 버퍼로 정렬 |
| 공백 | 250 ms 초과 시 파형과 필터를 재시작함. 10초 이하는 유효한 과거 특징을 보존하고 10초 초과 시 특징도 폐기함. 이 기준은 도착 간격이 아닌 측정 시각 간격임 |

입력 품질이 낮아지면 마지막 상태와 함께 마지막 **유효 판정 시각**을 저장함. SDK는 표본을 추가할 때만 동작하므로 외부 타이머로 무수신을 감지해야 함. 샘플은 전달이 7초 넘게 지연되면 마지막 판정 시각과 경과 시간을 표시하고 라벨 입력을 중지함. 늦은 판정도 측정 시각에 맞춰 기록함.

### 전달이 늦은 데이터 처리

1. 표본 일부가 마감에 늦었다는 통보가 오면 별도 진단으로 남김. 다음 정상 표본을 받을 때 측정 시각의 차이로 연속성을 판단함. 25 Hz로 측정한 표본이 한 개 빠진 경우 앞뒤 측정 간격은 약 80 ms임.
2. 수신 순서가 바뀔 수 있는 입력부에서는 시각순으로 정렬하되 개수와 대기 시간에 상한을 둠. 유효성 검사를 마친 연속 구간을 [SourceSink.samples](../samples/app/src/main/java/dev/wristhar/demo/SourceSink.java)에 한 번에 최대 64개씩 전달할 수 있음. 각 표본의 관측 시각은 같은 단조 시간축을 사용하고 anchorNs와 anchorMs는 같은 시점의 단조 시각과 달력 시각임.
3. 동일 연결의 일시 중단 통보는 `SourceSink.interrupt(reason)` 또는 SDK의 `interrupt()`로 전달함. 다음 유효 표본이 이전 측정에서 250 ms 이내면 기존 파형도 유지함. 250 ms 초과 시 새 구간에서 50개 격자 표본을 모음. 미착용은 `setWorn(false)`, 연결·사용자·시계 변경은 `reset()`으로 구분함. 신뢰할 수 없는 시각과 잘못된 표본은 전달하지 않음.
4. [기록 파일](Device-Checks.md)에서 측정과 계산 완료 시각의 차이를 확인함. 모델 실행 시간만으로 전송 지연을 추정할 수 없음.

## 4. 결과 해석

| 결과 | 의미 |
|---|---|
| null | 새 창이 아직 준비되지 않음. 매 표본마다 상태를 생성하지 않음 |
| timeNs | 이번 판정에 사용된 마지막 격자 시각. 표시할 때 관측 시각과 화면 갱신 시각의 차이를 기록 |
| historyWindows / missingWindows | 현재 창을 포함한 유효 창 수 / 그 이력 안에서 제외한 시간 슬롯 수. 두 값의 합은 최대 48 |
| gapNs / interrupted | 직전 판정 이후 발생한 250 ms 초과 측정 간격의 최댓값(없으면 0) / 입력부가 일시 중단을 알렸는지 여부. 재개 후 첫 결과에서 확인 |
| pose | −1 보류, 0 서기, 1 앉기, 2 눕기 |
| movement | −1 보류, 0 비이동, 1 걷기, 2 기타 이동 |
| probabilities / scores | 필터 전후 13개 점수. 자세 3, 이동 3, 차량 2, 창 전환 5 순서 |
| triggered / deltaG | 추가 검출기 실행 여부와 처음·마지막 평균 가속도 차이(g) |
| temporal | 50 × 5를 시간 우선으로 펼친 배열. 게이트가 닫힌 창은 전환 없음으로 채움 |
| events | 한 창에서 새로 발견한 전환 목록. code 1 앉기, 2 일어서기, 3 눕기, 4 누웠다 일어나기. timeNs는 동작 추정 시각, confidence는 검출기 점수 |

걷기 확정 시 서기 제약을 적용함. 기타 이동 시에는 자세를 독립적으로 유지함. 임계값을 넘긴 전환을 모두 알림으로 사용하면 불필요한 개입이 생길 수 있음. 사용자 확인은 별도 정책으로 관리함.

## 5. 이식 완료 확인

1. 합성 입력과 같은 단위·시간·순서로 재생하고 [71개 판정](../validation/README.md)을 확인함.
2. 10 Hz로 공급하면 첫 표본 기준 +4.9초에 첫 결과, 이후 2.5초마다 한 건이 나와야 함.
3. 긴 공백과 미착용을 넣고 기존 자세가 새 세션으로 이어지지 않는지 확인함.
4. 백그라운드 전환, 중지, 재시작 시 구독 해제와 세션 종료를 확인함. 최종 기기에서 지연·전력·누락률을 측정함.
