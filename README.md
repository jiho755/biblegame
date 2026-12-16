# 엠마오길

성경 빈칸 채우기 게임 (안드로이드). 본문은 성경전서 개역한글판입니다.

- `www/` 게임 화면, 그림, 성경 본문. 모두 앱 안에 들어가며 인터넷 없이 동작합니다.
- `firestore.rules` 기록 백업 보안 규칙 (Firebase 콘솔에 붙여 넣기)
- `android/` 게임을 보여 주는 안드로이드 앱 (`com.jiho.emmausgil`)
- `store/` 구글 플레이 등록용 그림

## 앱 만들기
- 시험용: `main`에 올리면 자동으로 만들어져 Releases의 **엠마오길 시험용 앱 (최신)** 에 올라갑니다.
- 스토어용: Actions에서 **스토어용 파일(AAB) 만들기** 를 실행합니다.

## 설치 없이 업데이트
앱은 켜질 때 `https://jiho755.github.io/biblegame/app/`의 `files.txt`를 보고 바뀐 게임 파일만 받아 둡니다.
- 시험용 앱(`app/test`): `main`의 `www/`가 바뀌면 자동으로 올라갑니다.
- 스토어 앱(`app/live`): `store` 태그가 가리키는 커밋의 `www/`만 올라갑니다. 태그를 옮긴 뒤 Actions에서 **안내 페이지와 새 게임 파일 올리기** 를 실행합니다.
- 자바 쪽(`android/`)이 바뀌면 앱을 다시 설치해야 합니다. 새 게임 파일이 새 자바 기능을 꼭 써야 하면 `tools/manifest.py`와 `Updates.java`의 `NATIVE`를 함께 올립니다.

## 광고와 결제
- 광고 번호는 `android/app/ads.properties`에 적습니다. 시험용 앱은 늘 구글의 시험용 광고를 씁니다.
- Play Console의 일회성 상품 ID: `no_ads`(광고 없애기), `support_small`, `support_medium`, `support_large`(후원)

글꼴: Galmuri (SIL Open Font License 1.1)
