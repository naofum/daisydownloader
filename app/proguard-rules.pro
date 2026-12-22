# 改修版 epublib は XmlPullSerializer / DOM を使用する。
# リフレクションに依存する箇所はないため、既定のルールのみで動作する。
-dontwarn javax.xml.stream.**
-dontwarn org.slf4j.**
