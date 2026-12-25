# 출처와 라이선스

**제비(SWallow, SW Allow)는 [Joyride](https://github.com/fundotinc/joyride)를 고쳐 만든 앱입니다.**

- 원저작자: Thomas Dimson and contributors, 배포 fun.inc
- 바탕이 된 버전: 커밋 `a4afc71`
- 원작의 라이선스: MIT. 저작권 문구와 전문은 [`LICENSE`](LICENSE)에 그대로 있습니다.
- 제비에서 바꾸고 더한 부분: Copyright (c) 2026 thornjsh.github.io. 원작과 같은 MIT 라이선스입니다.
- fun.inc, Google, OpenAI가 만들거나 후원하거나 보증한 앱이 아닙니다.

## 바꾼 내용 (2026년 12월)

- ChatGPT 로그인과 OpenAI Skydive 연결을 빼고, 본인 API 키로 쓰는 Gemini Live API 연결을 넣었습니다.
- 마이크와 음성 출력, 화면 사진 전송, 앱 이름으로 열기, 누르기 전 확인, 한국어 화면, 설정 도움말을 새로 만들었습니다.
- 블루투스와 이어폰이 있으면 그쪽으로 목소리를 내보내게 했습니다.
- 앱 이름과 "동글 제비" 캐릭터(아이콘, 움직이는 포인터, 알림, 빠른 설정, 위젯, 첫 화면), 설정 도움말 그림을 새로 만들었습니다.
- Joyride의 포인터 그림, 봉투 여는 장면, 설정 도움말 영상과 ChatGPT·fun.inc 표시를 뺐습니다.
- 음성 답을 필요할 때만, 항상, 글자로만 가운데 고르는 설정을 넣었습니다.
- 안드로이드에 바로 시키는 명령, 자동 종료 시간 설정, 실행 상한과 실행 기록을 넣었습니다.
- 글자로 찾아 누르기와 여러 동작 묶음, 포인터를 누르면 나오는 작은 메뉴와 일시정지, 사용량 보기, 민감정보가 보이면 멈추기, 버전 표시, 누를 곳을 짚어 주는 배우기 모드를 넣었습니다.
- 처음 말한 사람의 목소리만 골라 듣는 기능을 넣었습니다.
- 화면 누르기, 글자 입력, 화면 위 표시, 포인터가 움직이는 방식, 화면 배치는 대부분 Joyride의 것입니다.

## 함께 들어간 것

| 이름 | 라이선스 | 전문 |
|---|---|---|
| Joyride | MIT | `LICENSE`, `licenses/joyride.txt` |
| nOS setup 화면 코드 (Fun Limited Liability Company) | Apache 2.0 | `licenses/nos-setup.txt` |
| OkHttp, Okio, quickjs-kt, Kotlin, kotlinx.coroutines, AndroidX | Apache 2.0 | `licenses/libraries.txt`, `licenses/apache-2.0.txt` |
| QuickJS (Fabrice Bellard, Charlie Gordon), c-vector (Evan Teran) | MIT | `licenses/engine.txt` |
| CAM++ 목소리 비교 모델의 숫자 (3D-Speaker). 앱에 맞게 줄이고 순서를 바꿨습니다 | Apache 2.0 | `licenses/voiceprint.txt`, `licenses/apache-2.0.txt` |
| Public Suffix List (OkHttp 안의 자료) | MPL 2.0 | `licenses/libraries.txt` 에 주소 |

`licenses/` 는 `app/src/main/assets/licenses/` 입니다. 앱에서는 **더 보기 → 오픈소스 라이선스**에서 같은 내용을 볼 수 있습니다.

제비 그림은 이 앱을 위해 새로 그린 것이고, 원본은 `design/make.py` 입니다. 그림도 MIT 라이선스입니다.

코드의 꾸러미 이름 `inc.fun.joyride` 는 원작의 것을 그대로 둔 것입니다. fun.inc가 만들었다는 뜻이 아닙니다. 휴대폰에 설치되는 앱의 이름은 `app.swallow` 입니다.

Joyride는 fun.inc의, Gemini와 Android는 Google LLC의, ChatGPT는 OpenAI의 이름 또는 상표입니다.

## 다른 사람에게 줄 때

APK나 소스를 나눌 때는 `LICENSE`, `NOTICE.md`, `licenses/` 를 빼지 마세요. APK 안에는 이미 들어 있습니다.
