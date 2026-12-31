<p align="center"><img src="docs/images/swallow.png" width="160" alt="동글동글한 제비 캐릭터"></p>

# 제비 (SWallow)

**말로 부탁하면 화면을 보고 스스로 판단해 대신 눌러 주고, 배우고 싶을 때는 누를 곳을 짚어 주는 안드로이드 자율비서입니다.**

스마트폰이 어려운 분 곁에서 "여기를 눌러 보세요" 하고 알려 주는 도우미를 떠올리며 만들었습니다. 오픈소스 앱 [Joyride](https://github.com/fundotinc/joyride)를 고쳐, 본인의 Gemini API 키로 움직이게 했습니다.

[English](#english)

> [!CAUTION]
> ## 먼저 읽어 주세요
>
> **제비는 휴대폰 화면을 읽고 대신 누르는 시험용 앱입니다. 완성된 서비스가 아닙니다.**
>
> - **설치 파일은 어디에도 배포하지 않습니다.** 누가 제비라며 설치 파일이나 링크를 보내면 **가짜이거나 보이스피싱**입니다. 설치하지 마세요.
> - **보안 기능을 끄지 마세요.** 휴대폰이 설치를 막으면 거기서 멈추세요. 앱을 깔려고 보안 기능을 끄라는 말은 사기범이 쓰는 말입니다.
> - **켜 둔 동안 화면과 목소리가 Google로 갑니다.** 화면 사진(1초에 한 장 정도), 마이크 소리, 화면에 뜬 알림까지 전송됩니다. 무료 키로 보낸 것은 Google이 제품 개선에 쓰고 **사람이 볼 수도 있습니다.**
> - **은행 일, 결제, 비밀번호, 다른 사람의 개인정보에는 쓰지 마세요.** 민감한 화면에서 멈추는 기능이 있지만 놓치는 것이 있습니다. 그림 속 번호, 이름, 주소, 병력은 알아보지 못합니다.
> - **잘못 누를 수 있습니다.** 켜 둔 채 자리를 비우지 말고, 되돌릴 수 없는 일은 맡기지 마세요.
> - **다른 사람의 휴대폰에 함부로 설치하지 마세요.** 특히 어르신께는 무엇이 Google로 가는지 설명하고, 이해하고 동의하신 뒤에만 함께 하세요.
> - **본인의 API 키가 필요하고, 유료 키를 쓰면 요금이 나옵니다.** 키는 비밀번호처럼 지키세요.
> - **만 18세 이상만 쓸 수 있습니다.** Gemini API 약관이 그렇게 정하고 있고, 개발자의 전문적·업무적 용도로 내놓은 서비스라고 밝히고 있습니다.
>
> 이 소스는 있는 그대로 드리는 것이고, 쓰다가 생긴 문제를 책임지지 않습니다. 자세한 조건은 [LICENSE](LICENSE)에 있습니다.

![제비 0.8.0 화면. 누를 곳은 파란 테두리로, 전송처럼 조심할 버튼은 주황색 테두리로 짚어 줍니다.](docs/images/preview.png)

## 할 수 있는 일

- **부르면 듣기:** "제비야" 하고 부르면 "짹" 하고 답하고 듣습니다. 부르기 전에 들린 말에는 움직이지 않습니다. 그 말도 Google로 가는 것은 같습니다.
- **글로 부탁하기:** 말하기 어려운 곳에서는 글로 적어 부탁합니다. 그동안 마이크와 목소리는 꺼지고, 답도 글로 나옵니다.
- **내 방식 적어 두기:** "길 찾기는 카카오맵으로"처럼 늘 이렇게 해 달라는 것을 적어 두면 따릅니다. 무엇을 적어도 안전 규칙은 바뀌지 않습니다.
- **대신 눌러 주기:** "유튜브에서 트로트 검색해 줘", "내일 아침 7시 반에 깨워 줘"라고 말하면 제비가 합니다.
- **배우기:** "글자 크게 하는 법 알려 줘"라고 말하면 누를 곳을 하나씩 짚어 줍니다. 누르는 것은 사람이 하고, 배우는 동안 제비는 누르거나 입력하지 못합니다.
- **조심할 버튼은 먼저 묻기:** 보내기, 결제, 삭제, 예약 취소처럼 보이는 버튼은 누르기 전에 화면에서 물어봅니다.
- **민감한 화면에서 멈추기:** 은행·카드·증권 앱, 계좌·카드·주민등록번호가 보이는 화면, 비밀번호를 넣는 동안에는 화면과 소리를 보내지 않고 멈춥니다.

- **애매하면 되묻기:** 말이나 화면이 두 가지로 보이고 고르기에 따라 결과가 달라지면, 짐작하지 않고 묻게 했습니다.

## 제비가 일하는 방식

제비는 앱마다, 상황마다 정해 둔 순서대로 움직이지 않습니다. 어느 앱에서나 통하는 원칙 몇 가지를 주고, 나머지는 Gemini가 화면을 보고 스스로 정합니다.

1. 부탁받은 일이 화면에서 확인될 때까지 이어 갑니다.
2. 버튼 이름은 기억이나 짐작이 아니라 지금 화면에서 읽습니다.
3. 사용자만 정할 수 있는 것이 빠졌거나 뜻이 애매하면 묻습니다.
4. 뜻대로 안 되면 되풀이하지 않고 다른 길을 찾고, 길이 없으면 알립니다.

**안전 규칙만은 Gemini의 판단에 맡기지 않습니다.** 민감한 화면에서 멈추기, 조심할 버튼 앞에서 묻기, 배우는 동안 누르지 않기, 한 부탁에 30번까지만 움직이기는 앱이 직접 막습니다. 그래도 놓치는 것이 있으니 위의 주의를 꼭 지켜 주세요.

## 어디까지 확인했나요

| 확인한 것 | 아직 모르는 것 |
|---|---|
| 0.4.0까지의 누르기, 입력, 블루투스 소리는 만든 이의 휴대폰에서 써 보았습니다 | 다른 기종에서 잘 되는지 |
| 0.5.0~0.8.0의 메뉴, 민감정보 막기, 배우기 모드는 가상 휴대폰과 가짜 Gemini로 시험했습니다 | 진짜 Gemini가 카카오톡 같은 앱에서 얼마나 잘 가르치는지, 진짜 은행 앱에서 잘 멈추는지 |
| 0.7.0의 배우기 모드를 만든 이의 휴대폰에서 써 보고, 찾은 문제를 0.7.1에서 고쳤습니다 | 고친 뒤 실제 휴대폰에서 잘 이어지는지 |
| 0.8.0에서 상황별 규칙을 줄이고 원칙으로 바꿨습니다. 가상 휴대폰 시험에서 두 묶음이 끝까지 가지 못한 것을 나중에 알았습니다 | 진짜 Gemini가 스스로 잘 판단하는지, 애매할 때 알맞게 되묻는지, 말이 많아지지 않는지 |
| 0.8.1에서 "예약 취소" 버튼과 하이픈 없는 계좌·주민등록번호를 놓치던 것을 고쳤습니다. 컴퓨터 시험은 모두 통과했고, 가상 휴대폰 시험은 설정 앱에서 찾아 누르는 묶음 하나가 끝까지 가지 못했습니다 | 실제 휴대폰에서 앱마다 제대로 묻고 막는지 |
| 0.8.2에서 늦게 뜨는 화면을 더 기다리게 했습니다. 꾸며 낸 느린 화면으로 확인했습니다. 가끔 너무 일찍 포기하던 빈틈을 0.8.5에서 찾아 고쳤습니다. 가상 휴대폰의 설정 앱에서 찾아 누르는 묶음은 여전히 끝까지 가지 못합니다 | 실제 휴대폰에서 끝까지 가는지 |
| 0.8.3에서 처음 말한 사람의 목소리만 듣게 했지만, 만든 이의 휴대폰에서 본인 말까지 막아 0.8.5에서 뺐습니다 | |
| 0.8.4에서 늦어지면 글로 알리고, 할 일이 남았으면 말없이 끝내지 않게 했습니다. 만든 이의 휴대폰에서 기다려 달라는 글이 나오는 것을 보았습니다 | 진짜 Gemini가 알맞게 묻는지 |
| 0.9.0에서 "제비야" 하고 불러야 듣게 하고, 음량 낮추기 버튼으로 멈추게 했습니다. 가상 휴대폰과 가짜 Gemini로 시험했습니다 | 진짜 Gemini가 "제비야"를 잘 받아 적는지, 여러 사람이 있는 곳에서 쓸 만한지 |
| 0.10.0에서 내 방식 적어 두기와 글로 부탁하기를 넣었습니다. 가상 휴대폰과 가짜 Gemini로 시험했습니다 | 다른 앱 위에 뜬 글 칸에서 삼성 자판도 잘 열리는지, 진짜 Gemini가 내 방식을 잘 따르는지 |
| 제비의 답은 글로도 화면에 나옵니다 | 화면을 읽어 주는 토크백과 함께 써 보지 않았습니다 |

자세한 시험 결과는 [docs/시험기록.md](docs/시험기록.md)에 있습니다.

## 직접 만들어 써 보려면

**이 저장소는 소스만 공개합니다.** 설치 파일(APK)은 없습니다. 써 보시려면 본인의 PC에서 앱을 만들어 본인의 휴대폰에 설치해야 합니다.

> [!WARNING]
> **위의 [먼저 읽어 주세요](#먼저-읽어-주세요)를 읽고, 괜찮다고 판단한 분만 진행하세요.** 접근성이라는 아주 강한 권한을 켜야 합니다. 평소 쓰는 휴대폰보다 시험용 휴대폰이나 PC의 가상 휴대폰을 권합니다.

처음 해 보는 분은 **[만들기와 설치 안내](docs/만들기와설치.md)** 를 처음부터 차례로 따라 하세요. 큰 순서는 이렇습니다.

1. PC에 Android Studio(Quail 4, 2026.1.4 이상)를 설치합니다.
2. 이 저장소의 소스를 내려받아 엽니다.
3. 안드로이드 13 이상 휴대폰을 케이블로 연결하고 설치합니다.
4. 본인의 Gemini API 키를 넣고 접근성을 켭니다.
5. 끝나면 USB 디버깅과 접근성을 다시 끕니다.

요즘 갤럭시는 보안 기능이 3번을 막을 수 있습니다. 그때는 끄지 말고 멈춰 주세요.

## 만든 이의 말

처음에는 혼자 쓰려고 만들었습니다. 만들다 보니 스마트폰이 서툰 분이나 시각·청각장애가 있는 분께도 도움이 될 수 있겠다는 생각이 들었습니다. 저는 개발자가 아니고, AI의 도움을 받아 만들었습니다. 널리 배포하기보다 이런 방향이 가능하다는 것을 보여 드리고 싶습니다.

개인이 시험 삼아 만든 것이라 문의에 답하거나 계속 고쳐 드린다고 약속하지는 못합니다. 소스는 자유롭게 가져다 고쳐 쓰세요.

## 문서

| 문서 | 내용 |
|---|---|
| [docs/만들기와설치.md](docs/만들기와설치.md) | 처음 하는 분을 위한 앱 만들기, 설치, 처음 켜기 |
| [docs/사용안내.md](docs/사용안내.md) | 배우기 모드, 할 수 있는 말, 설정, 문제 해결 |
| [docs/개발안내.md](docs/개발안내.md) | 고칠 곳, 시험하는 방법, Joyride와 달라진 점 |
| [docs/시험기록.md](docs/시험기록.md) | 확인한 것과 확인하지 못한 것 |
| [CHANGELOG.md](CHANGELOG.md) | 버전마다 바뀐 것 |
| [NOTICE.md](NOTICE.md) | 출처, 바꾼 내용, 함께 들어간 오픈소스 |

## 출처와 라이선스

[MIT 라이선스](LICENSE)입니다. 저작권 표시와 라이선스 글을 함께 남기면 누구나 쓰고, 고치고, 나눌 수 있습니다.

- 원작 Joyride: Copyright (c) 2026 Thomas Dimson and contributors, 배포 [fun.inc](https://fun.inc/)
- 제비에서 바꾸고 더한 부분: Copyright (c) 2026 thornjsh.github.io

제비는 fun.inc, Google, OpenAI와 관계없는 개인 프로젝트이며, 이들이 만들거나 보증한 앱이 아닙니다. Gemini와 Android는 Google LLC의 상표입니다.

---

## English

**SWallow (제비, "jebi") is an experimental autonomous Android assistant for people who find smartphones hard.** Ask in plain speech and it looks at the screen, decides the next step and taps for you, or turn on learning mode and it points at the next place to press while you do the pressing yourself.

It follows a few general principles instead of scripts for each app: carry the request through, read the screen instead of guessing, ask when something is unclear, and check the result. Safety rules are fixed in the app and are not left to the model.

It is a modified version of [Joyride](https://github.com/fundotinc/joyride) that uses the Gemini Live API with your own key. The app has Korean and English screens; the documents are in Korean.

Since 0.9.0 it waits for its name: say "jebiya" (제비야), hear a chirp, then ask. The name is found in what Gemini writes down, so speech before the name still goes to Google. So far this was tested only on an emulator with a stand-in for Gemini. Since 0.10.0 you can also write a request instead of speaking, and keep short lines about how you like things done ("use KakaoMap for directions"). Nothing written there changes the safety rules.

> [!CAUTION]
> - **No installer is distributed anywhere.** If someone sends you an APK or a link for this app, do not install it.
> - **Do not turn off your phone's security features to install it.** If the phone blocks it, stop.
> - **Your screen, voice and notifications go to Google while it runs.** With an unpaid key, Google may use them to improve its products and people may review them. Keep it away from banking, passwords and other people's data.
> - **It can press the wrong thing.** The newest features, learning mode included, were tested only on an emulator with a stand-in for Gemini.
> - **You must be 18 or older** under the Gemini API terms. In the EEA, Switzerland and the UK, the terms allow only the paid service for apps made available to users. A paid key costs money.

Source only: build it yourself with Android Studio Quail 4 (2026.1.4) or newer, or `./gradlew assembleDebug` with JDK 21 and Android SDK 37. It needs Android 13 or later.

[MIT License](LICENSE). Not affiliated with fun.inc, Google or OpenAI.
