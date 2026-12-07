package com.pixeltv.client.mcef;

import com.pixeltv.PixelTv;
import org.cef.CefSettings;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * How JudeTV wants Chromium set up (applied by CefUtilMixin while MCEF starts it).
 *
 * <ul>
 *   <li>A normal Chrome user agent. Out of the box MCEF calls itself "MCEF/2" where the browser
 *   name goes, so sites can't tell it's Chrome. Captchas (Cloudflare, hCaptcha, reCAPTCHA) treat
 *   an unknown browser as a bot and fail or loop, which broke Anime Nexus.</li>
 *   <li>Normal web security. MCEF turns Chromium's same-origin protection off for every page;
 *   captchas notice that too, and it also let any website on the TV read other sites' data.
 *   Nothing on the TV needs it off.</li>
 * </ul>
 */
public final class BrowserTweaks {
    /** Chromium inside MCEF 2.1.6 is version 116; Chrome itself only sends the major version. */
    static final String CHROME_MAJOR = "116";

    public static String[] switches(String[] in) {
        List<String> out = new ArrayList<>();
        for (String s : in) {
            if (s != null && s.startsWith("--disable-web-security")) continue;
            out.add(s);
        }
        if (out.size() != in.length) PixelTv.LOGGER.info("JudeTV: keeping Chromium's web security on");
        try {
            if (!com.pixeltv.client.ClientConfig.get().browserGpu) {
                out.add("--disable-gpu");
                out.add("--disable-gpu-compositing");
                PixelTv.LOGGER.info("JudeTV: TV browsers draw on the CPU (browserGpu = false in pixeltv-client.json)");
            }
        } catch (RuntimeException e) {
            PixelTv.LOGGER.warn("JudeTV: couldn't read the client config for browser options", e);
        }
        return out.toArray(new String[0]);
    }

    public static CefSettings settings(CefSettings s) {
        try {
            String ua = userAgent();
            s.user_agent = ua;
            s.user_agent_product = null;
            PixelTv.LOGGER.info("JudeTV: browser user agent: {}", ua);
        } catch (RuntimeException e) {
            PixelTv.LOGGER.warn("JudeTV: couldn't set the browser user agent", e);
        }
        return s;
    }

    static String userAgent() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String platform;
        if (os.contains("win")) platform = "Windows NT 10.0; Win64; x64";
        else if (os.contains("mac")) platform = "Macintosh; Intel Mac OS X 10_15_7";
        else platform = arch.contains("aarch64") || arch.contains("arm") ? "X11; Linux aarch64" : "X11; Linux x86_64";
        return "Mozilla/5.0 (" + platform + ") AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                + CHROME_MAJOR + ".0.0.0 Safari/537.36";
    }

    private BrowserTweaks() { }
}
