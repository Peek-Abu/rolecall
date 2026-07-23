package com.rolecall.provider;

public final class HtmlText {
  public static final int MAX_DESCRIPTION_CHARS = 20000;

  private HtmlText() {}

  /** Decode common HTML entities, strip tags, collapse whitespace, cap length. */
  public static String toPlainText(String html) {
    if (html == null) return null;
    String s = html
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replaceAll("<[^>]+>", " ")
        .replaceAll("\\s+", " ")
        .trim();
    return s.length() > MAX_DESCRIPTION_CHARS ? s.substring(0, MAX_DESCRIPTION_CHARS) : s;
  }
}
