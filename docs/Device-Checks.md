# 워치와 폰에서 검증하기

[실행 방법](../README.md) · [입력 계약](Integration.md) · [모델 출력 비교](../validation/README.md)

## 1. 같은 입력으로 계산 결과 확인

설치 후 각 기기에서 **예시 재생** 선택. 동봉한 합성 입력 1,800개가 순서대로 들어오며, 워치 단독으로도 실행 가능함. 재생 중 화면이 꺼져 기기가 절전 상태에 들어가면 재생 시간이 길어질 수 있음. **재생 완료**를 확인한 뒤 한 번의 기록을 검증함. 이 단계에서 착용과 실제 동작은 필요하지 않음.

디버그 빌드에서만 다음과 같이 앱 전용 파일을 읽을 수 있음. 수집한 파일은 작업용 디렉터리에 따로 보관함. PowerShell에서는 파일 바이트를 보존하는 7.4 이상 사용 권장.

~~~sh
adb -s WATCH_SERIAL exec-out run-as dev.wristhar.demo cat files/replay-states.csv > watch-states.csv
adb -s WATCH_SERIAL exec-out run-as dev.wristhar.demo cat files/replay-events.csv > watch-events.csv
python tools/check_device.py watch-states.csv watch-events.csv
~~~

정확히 한 번의 완전한 재생에서 상태 71개, 추가 검출기 호출 41회, 전환 6건이 기대됨. 재생을 반복하면 기존 파일 뒤에 행이 추가됨. 여러 번 실행한 경우 `source_ns`가 처음으로 돌아가는 지점에서 파일을 구분해 **한 세션**의 판정과 대응하는 이벤트만 골라야 함. 파일 헤더는 유지함.

### 이전 버전 워치 실측 예시

Wear OS 워치 한 대의 32비트 ARM 런타임에서 3분 길이의 합성 입력으로 확인한 결과임.

| 확인 항목 | 실측값 |
|---|---:|
| 필터 적용 후 자세·이동 조합 일치 | 71 / 71창 |
| 추가 전환 검출기 실행 | 41회 |
| 검출 방향 및 시각 일치 | 6 / 6건 |
| 상태 확률 최대 절대 오차 | 0.000001312 |
| 판정이 나온 SDK 호출의 중앙값 / 95백분위 | 12.636 / 37.190 ms |

동일 입력에 대해 기준 구현과 일치하는지 확인한 결과임. 착용 중 분류 정확도, 화면이 꺼진 동안의 센서 수신율 및 배터리 사용량은 각각 별도로 측정해야 함.

## 2. 센서와 전송 경로 확인

1. 손목에 워치를 착용한 뒤 워치의 **실시간 시작**을 누름. 기기가 착용 감지 센서를 제공하면 미착용 동안 추론을 멈추고 재착용 후 처음부터 다시 수집함.
2. 폰에서 **실시간 시작**을 누름. 두 앱은 같은 앱 ID와 서명으로 연결됨. 폰에 표시되는 파형은 워치에서 받은 3축 가속도임.
3. 폰 화면에서 최근 50개 표본, 최근 1분의 자세·이동·조건·전환, 입력 주파수, 공백 횟수와 모델 지연 확인. 워치의 **판정 맞음**을 누르면 누르기 직전에 화면에 표시된 판정 시각과 누른 시각이 함께 저장됨.
4. 폰에서 **기록 중지** 후에도 워치 자체 추론이 이어지는지 확인함. 워치도 중지하고 수집 알림이 사라지는지 확인함.

폰은 연결된 노드 하나를 선택해 4초 간격으로 전송을 요청함. 워치는 실시간 실행 중에만 5개 표본씩 보내고, 요청이 12초 동안 갱신되지 않으면 전송을 멈춤. 동시에 처리 중인 전송은 두 건으로 제한하며 한도를 넘은 묶음은 보내지 않음. 연결이 잠깐 끊긴 경우 나중에 모든 기록을 복구하는 전송 방식은 아님. 지연·누락에 따라 두 기기의 이력이 달라질 수 있음.

## 3. 결과 파일

파일명 앞에 실시간은 `live-`, 합성은 `replay-`가 붙음. 각 파일은 8 MiB에 도달하면 이전 파일 한 개를 유지하면서 교체함. 앱 삭제 시 앱 전용 기록도 삭제됨. 원시 파형은 메모리에서 처리하고 CSV에는 판정과 이벤트만 기록함.

| 파일 | 열과 의미 |
|---|---|
| states.csv | time_ms는 판정의 달력 시각, source_ns는 격자 시각. pose와 movement는 최종 상태, duration_ms는 해당 조합의 연속 시간. worn은 1 착용, 0 미착용, −1 미확인. 추론이 멈춘 미착용 시간에는 판정 행이 없음 |
| states.csv | hz는 표본 간격으로 추정한 입력률, gaps는 공백·초기화 누계, latency_ms는 결과를 생성한 SDK 호출 시간. triggered는 추가 계산 여부, delta_g는 트리거 크기, raw0…12 및 filtered0…12는 필터 전후 점수 |
| events.csv | decision_ms는 이벤트가 검출된 창의 종료 시각, peak_ms는 추정 동작 시각, direction은 네 방향 코드, score는 전환 확률 |
| labels.csv | decision_ms는 사용자가 본 판정 시각, response_ms는 실제 입력 시각, label은 한 번에 선택한 값. 응답은 학습 정답으로 자동 적용되지 않음 |
| live-timing.csv | time_ms와 source_ns는 원래 판정 시각, completed_ms는 실제 처리 완료 시각, delay_ms는 두 달력 시각의 차이임. 모델 1회 실행 시간은 states.csv의 latency_ms로 별도 기록함. 기기 간 시각 차이나 달력 변경의 영향을 받을 수 있음 |
| diagnostics.csv | notice는 입력부 알림, interrupt는 일시 경계, delayed는 전달 지연, resumed는 최신 판정으로 복귀, reset은 세션 초기화, wear는 착용 경계임. 일시 경계의 실제 공백 여부는 다음 continuity 행에서 확인 |
| continuity.csv | 판정 시각, 표본 시각, 유효 이력 수, 건너뛴 슬롯 수, 가장 긴 공백(ns), 일시 경계 통보 여부. 판정별 한 행 |
| prior.csv | 임시 표시가 가능한 시점과 신뢰도 변경을 기록함. time_ms는 기록 시각, decision_ms는 기준 판정 시각. pose=−1과 신뢰도 0은 표시 종료. 화면을 실제로 보았다는 의미가 아님 |

화면을 끈 상태에서도 판정 **시각이 계속 증가하는지** 확인함. 7초를 넘긴 전달 지연이나 입력 중단 시 [이전 자세 추정 또는 대기](figures/phone-gap.png)로 표시하고 라벨 입력을 잠금. 미착용 시 추정을 중지함. 최근 1분은 판정 시각에 따라 비워지며 새 판정이 들어와도 이전 기록을 한꺼번에 지우지 않음. 앱을 다시 시작하면 그래프는 새 세션부터 표시함.

워치를 들어 화면을 보는 동작이 라벨과 섞일 수 있어 판정 시각과 응답 시각을 분리함. 두 시각 사이의 센서 구간과 바로 뒤의 동작은 별도 표시해 검토함. 미응답을 오답으로 간주하지 않음.

~~~sh
adb -s WATCH_SERIAL exec-out run-as dev.wristhar.demo cat files/live-states.csv > watch-live.csv
adb -s WATCH_SERIAL exec-out run-as dev.wristhar.demo cat files/live-diagnostics.csv > watch-diagnostics.csv
adb -s PHONE_SERIAL exec-out run-as dev.wristhar.demo cat files/live-states.csv > phone-live.csv
adb -s PHONE_SERIAL exec-out run-as dev.wristhar.demo cat files/live-timing.csv > phone-timing.csv
python tools/compare.py watch-live.csv phone-live.csv --tolerance-ms 250
~~~

진단 파일은 첫 진단 이벤트가 발생한 후에만 생성됨. 비교 도구는 같은 워치의 같은 단조 시각을 사용한 경우에 적용함. 각 창은 한 번만 대응되며 시각이 맞지 않은 창도 집계함. 양쪽 보류를 포함한 일치 수와 양쪽 모두 확정된 경우의 일치 수를 구분함. 시간축이 다르면 동기화 오차를 먼저 확인해야 함. 입력을 따로 수집한 두 경로의 일치율로 분류 정확도를 추정할 수 없음.

## 4. 장시간 동작과 전력

- 두 앱은 사용자가 시작한 동안 포그라운드로 실행함. 워치에 깨우기 기능이 있는 가속도 센서가 없을 때만 측정 중 제한 시간 60초의 CPU 잠금을 45초마다 갱신함. 중지 시 센서 등록, 통신, 잠금과 모델 세션을 해제함.
- 입력 주기, 화면 켜짐 시간, 배터리 잔량과 충전 상태, 착용 조건을 함께 기록함. 동일한 시간·동작 조건에서 대기, 워치 자체 추론, 폰 전송을 포함한 병행 추론을 각각 반복해 시간당 방전량과 판정 누락을 비교함.
- 전원 연결 상태에서 얻은 추론 지연은 방전량 측정과 분리함. 단순 호출 비율이나 MAC 수로 기기 사용 시간을 추정하지 않음. 비교를 마치면 임시 측정을 중지함.
