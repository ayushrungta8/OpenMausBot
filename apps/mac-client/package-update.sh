#!/bin/bash
set -euo pipefail
app=$1
version=$2
dmg=$3
sign_update=$4
asset_dir=$(dirname "$dmg")
plist="$app/Contents/Info.plist"
public_key=$(/usr/libexec/PlistBuddy -c 'Print :SUPublicEDKey' "$plist")
APPCAST_PUBLIC_KEY="$public_key" node --input-type=module <<'JS'
import { createPrivateKey, createPublicKey } from "node:crypto";
const seed = Buffer.from(process.env.OMB_MAC_UPDATE_SIGNING_SEED ?? "", "base64");
if (seed.length !== 32) throw new Error("Configure the OpenMausBot Mac update signing key");
const key = createPrivateKey({
  key: Buffer.concat([Buffer.from("302e020100300506032b657004220420", "hex"), seed]),
  format: "der",
  type: "pkcs8",
});
const publicKey = createPublicKey(key).export({ format: "der", type: "spki" }).subarray(-32);
if (publicKey.toString("base64") !== process.env.APPCAST_PUBLIC_KEY) {
  throw new Error("The Mac update signing key does not match the app");
}
JS
signature=$(printf '%s' "$OMB_MAC_UPDATE_SIGNING_SEED" | "$sign_update" --ed-key-file - -p "$dmg")
build=$(/usr/libexec/PlistBuddy -c 'Print :CFBundleVersion' "$plist")
python3 - "$asset_dir/appcast.xml" "$dmg" "$version" "$build" "$signature" <<'PY'
from pathlib import Path
import sys
from xml.etree import ElementTree as ET

xml_path, dmg_path, version, build, signature = sys.argv[1:]
dmg = Path(dmg_path)
sparkle = "http://www.andymatuschak.org/xml-namespaces/sparkle"
ET.register_namespace("sparkle", sparkle)
release = f"https://github.com/ayushrungta8/OpenMausBot/releases/tag/ayush-v{version}"
rss = ET.Element("rss", version="2.0")
channel = ET.SubElement(rss, "channel")
ET.SubElement(channel, "title").text = "OpenMausBot Client"
item = ET.SubElement(channel, "item")
ET.SubElement(item, "title").text = f"OpenMausBot Client {version}"
ET.SubElement(item, "link").text = release
ET.SubElement(item, f"{{{sparkle}}}version").text = build
ET.SubElement(item, f"{{{sparkle}}}shortVersionString").text = version
ET.SubElement(item, f"{{{sparkle}}}minimumSystemVersion").text = "14.0"
ET.SubElement(item, "enclosure", {
    "url": f"https://github.com/ayushrungta8/OpenMausBot/releases/download/ayush-v{version}/{dmg.name}",
    "type": "application/octet-stream",
    "length": str(dmg.stat().st_size),
    f"{{{sparkle}}}edSignature": signature,
})
ET.ElementTree(rss).write(xml_path, encoding="UTF-8", xml_declaration=True)
PY
printf '%s' "$OMB_MAC_UPDATE_SIGNING_SEED" | "$sign_update" --ed-key-file - "$asset_dir/appcast.xml"
