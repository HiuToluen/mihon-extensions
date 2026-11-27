"""Builds the extension repo branch (index.pb / index.json / repo.json + apks).

Usage: python publish.py <output_dir> <signing_key_sha256> <owner/repo>
Run from the repository root after `assembleRelease`.
"""

import gzip
import json
import shutil
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import index_pb2  # noqa: E402
from google.protobuf import json_format  # noqa: E402

out_dir = Path(sys.argv[1])
signing_key = sys.argv[2].strip().lower()
github_repo = sys.argv[3]

REPO_NAME = "Manga VN (cá nhân)"
RAW_REPO = f"https://raw.githubusercontent.com/{github_repo}/repo"
RAW_MAIN = f"https://raw.githubusercontent.com/{github_repo}/main"
ROOT = Path.cwd()

apk_dir = out_dir / "apk"
apk_dir.mkdir(parents=True, exist_ok=True)

extensions = []

for info_file in sorted(ROOT.glob("src/*/*/build/keiyoushi-source-info.json")):
    info = json.loads(info_file.read_text(encoding="utf-8"))
    apk = next((info_file.parent / "outputs/apk/release").glob("*.apk"))
    shutil.copy2(apk, apk_dir / apk.name)

    module_icon = Path("src") / info["module"].replace(".", "/") / "res/mipmap-xhdpi/ic_launcher.png"
    icon_path = module_icon if (ROOT / module_icon).exists() else Path("core/src/main/res/mipmap-xhdpi/ic_launcher.png")

    extensions.append(
        index_pb2.Extension(
            name=info["name"],
            packageName=info["packageName"],
            resources=index_pb2.Resources(
                apkUrl=f"{RAW_REPO}/apk/{apk.name}",
                iconUrl=f"{RAW_MAIN}/{icon_path.as_posix()}",
            ),
            extensionLib=info["extensionLib"],
            versionCode=info["versionCode"],
            versionName=info["versionName"],
            contentWarning=info["contentWarning"],
            sources=[
                index_pb2.Source(
                    id=int(source["id"]),
                    name=source["name"],
                    language=source["lang"],
                    homeUrl=source["baseUrl"],
                    mirrorUrls=source.get("mirrorUrls", []),
                )
                for source in info["sources"]
            ],
        )
    )

if not extensions:
    sys.exit("No built extensions found (src/*/*/build/keiyoushi-source-info.json)")

index = index_pb2.Index(
    name=REPO_NAME,
    badgeLabel="VN",
    signingKey=signing_key,
    contact=index_pb2.Contact(website=f"https://github.com/{github_repo}"),
    extensionList=index_pb2.ExtensionList(extensions=extensions),
)

(out_dir / "index.pb").write_bytes(gzip.compress(index.SerializeToString(deterministic=True), mtime=0))
(out_dir / "index.json").write_text(
    json_format.MessageToJson(index, preserving_proto_field_name=True), encoding="utf-8"
)
(out_dir / "repo.json").write_text(
    json.dumps(
        {
            "index_v2": f"{RAW_REPO}/index.pb",
            "meta": {
                "name": REPO_NAME,
                "website": f"https://github.com/{github_repo}",
                "signingKeyFingerprint": signing_key,
            },
        },
        ensure_ascii=False,
        indent=2,
    ),
    encoding="utf-8",
)
(out_dir / "README.md").write_text(
    f"# {REPO_NAME}\n\nThêm kho này vào Mihon bằng link:\n\n`{RAW_REPO}/index.pb`\n",
    encoding="utf-8",
)
print(f"Published {len(extensions)} extensions to {out_dir}")
