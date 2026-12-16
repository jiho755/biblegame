"""www 폴더의 파일 목록(files.txt)을 만든다. 첫 줄은 '버전 앱기능번호', 그다음은 'sha256 경로'.
앱은 이 목록을 비교해 바뀐 파일만 받는다. 앱기능번호(NATIVE)는 자바 쪽 새 기능이 꼭 필요할 때만 올린다.
사용: python3 tools/manifest.py <폴더> <버전>"""
import hashlib, pathlib, sys
NATIVE = 1
root = pathlib.Path(sys.argv[1])
rows = [f"{hashlib.sha256(p.read_bytes()).hexdigest()} {p.relative_to(root).as_posix()}"
        for p in sorted(root.rglob('*')) if p.is_file() and p.name != 'files.txt']
(root / 'files.txt').write_text(f"{int(sys.argv[2])} {NATIVE}\n" + "\n".join(rows) + "\n")
print(len(rows), 'files, version', sys.argv[2])
