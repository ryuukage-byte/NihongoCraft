package dev.nihongocraft.client.lyrics;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;

/**
 * What Windows says is playing right now (Spotify, a browser tab with YouTube, Apple Music, ...),
 * read from the system media controls (the same source as the volume flyout on Windows 10/11).
 *
 * Java cannot call those Windows APIs itself, so a small PowerShell script (built into Windows,
 * nothing to install) runs hidden in the background and prints one JSON line a second. Between
 * lines the position is moved forward with the clock, so lyrics stay smooth. On other systems
 * this does nothing and {@link #current()} is always null.
 */
final class NowPlaying {
    private static final Logger LOG = LogUtils.getLogger();
    private static final long RESTART_PAUSE_MS = 30_000, STALE_MS = 6_000;
    private static final int MAX_RESTARTS = 5;

    /** One song as Windows reports it. {@code positionMs} was true at {@code atMs} (wall clock). */
    record Track(String app, String title, String artist, String album, long durationMs,
                 long positionMs, long atMs, boolean playing, double rate) {
        String key() {
            return app + '\u0000' + title + '\u0000' + artist + '\u0000' + album;
        }

        /** Where the song is now, in ms. */
        long positionNow(long nowMs) {
            long p = playing ? positionMs + Math.round((nowMs - atMs) * rate) : positionMs;
            if (durationMs > 0) p = Math.min(p, durationMs);
            return Math.max(0, p);
        }
    }

    private static volatile Track track;
    private static volatile long lastLineAt;
    private static Thread reader;
    private static Process process;
    private static long nextStart;
    private static int restarts;

    private NowPlaying() {}

    static boolean supported() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows");
    }

    /** The song playing now, or null (nothing playing, helper not running, or not Windows). */
    static Track current() {
        ensureRunning();
        Track t = track;
        if (t == null || System.currentTimeMillis() - lastLineAt > STALE_MS) return null;
        return t;
    }

    /** Stops the helper (game closing). */
    static synchronized void stop() {
        if (process != null) process.destroy();
        process = null;
    }

    private static synchronized void ensureRunning() {
        if (!supported() || (process != null && process.isAlive())) return;
        long now = System.currentTimeMillis();
        if (now < nextStart || restarts >= MAX_RESTARTS) return;
        nextStart = now + RESTART_PAUSE_MS;
        restarts++;
        try {
            String encoded = Base64.getEncoder().encodeToString(
                    script(ProcessHandle.current().pid()).getBytes(StandardCharsets.UTF_16LE));
            process = new ProcessBuilder(List.of("powershell.exe", "-NoProfile", "-NonInteractive",
                    "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-EncodedCommand", encoded))
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            Process p = process;
            reader = new Thread(() -> read(p), "NihongoCraft-NowPlaying");
            reader.setDaemon(true);
            reader.start();
            if (restarts == 1) Runtime.getRuntime().addShutdownHook(new Thread(NowPlaying::stop));
        } catch (Exception e) {
            LOG.warn("Nihongo Craft: could not start the now-playing reader ({})", e.toString());
        }
    }

    private static void read(Process p) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                Track t = parse(line, System.currentTimeMillis());
                if (t == PARSE_ERROR) continue;
                track = t;
                lastLineAt = System.currentTimeMillis();
                restarts = 0; // it works: a later crash may restart it again
            }
        } catch (Exception e) {
            LOG.debug("Nihongo Craft: now-playing reader stopped", e);
        }
        track = null;
    }

    private static final Track PARSE_ERROR = new Track("", "", "", "", 0, 0, 0, false, 1);

    /**
     * One line from the helper: {} when nothing plays, else the song. Returns null for "nothing
     * playing" and {@link #PARSE_ERROR} for a line that is not understood.
     */
    static Track parse(String line, long receivedMs) {
        try {
            line = line.replace("﻿", "").trim();
            if (line.isEmpty()) return PARSE_ERROR;
            JsonObject o = JsonParser.parseString(line).getAsJsonObject();
            if (o.has("error")) {
                LOG.debug("Nihongo Craft: now-playing reader: {}", str(o, "error"));
                return PARSE_ERROR;
            }
            String title = str(o, "title");
            if (title.isBlank()) return null;
            String status = str(o, "status");
            long position = num(o, "positionMs");
            long updated = num(o, "updatedMs");
            // Apps report when the position was last true. Some never fill it in (0) or the clock
            // is off; then take the moment the line came in.
            long at = updated > 0 && updated <= receivedMs + 2_000 && receivedMs - updated < 6 * 3_600_000L
                    ? updated : receivedMs;
            double rate = o.has("rate") && !o.get("rate").isJsonNull() ? o.get("rate").getAsDouble() : 1.0;
            if (!(rate > 0 && rate < 4)) rate = 1.0;
            return new Track(str(o, "app"), title.trim(), str(o, "artist").trim(), str(o, "album").trim(),
                    Math.max(0, num(o, "durationMs")), Math.max(0, position), at,
                    "Playing".equalsIgnoreCase(status), rate);
        } catch (RuntimeException e) {
            return PARSE_ERROR;
        }
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    private static long num(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() ? 0 : e.getAsLong();
    }

    /**
     * The helper. Prefers a session that is playing (a paused browser tab must not hide Spotify),
     * else the one Windows calls current. Quits by itself when the game is gone.
     */
    static String script(long parentPid) {
        return """
                $ErrorActionPreference = 'Stop'
                [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding $false
                Add-Type -AssemblyName System.Runtime.WindowsRuntime
                $asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
                    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and
                    $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' } | Select-Object -First 1
                function Await($op, [Type]$type) {
                    $task = $asTask.MakeGenericMethod($type).Invoke($null, @($op))
                    [void]$task.Wait(5000)
                    $task.Result
                }
                $mgrType = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime]
                $propsType = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties, Windows.Media.Control, ContentType = WindowsRuntime]
                $mgr = Await ($mgrType::RequestAsync()) $mgrType
                while ($true) {
                    if (-not (Get-Process -Id %d -ErrorAction SilentlyContinue)) { exit }
                    $out = '{}'
                    try {
                        $pick = $null
                        foreach ($s in $mgr.GetSessions()) {
                            if ($s.GetPlaybackInfo().PlaybackStatus.ToString() -eq 'Playing') { $pick = $s; break }
                        }
                        if (-not $pick) { $pick = $mgr.GetCurrentSession() }
                        if ($pick) {
                            $p = Await ($pick.TryGetMediaPropertiesAsync()) $propsType
                            $tl = $pick.GetTimelineProperties()
                            $pb = $pick.GetPlaybackInfo()
                            $rate = 1.0
                            if ($pb.PlaybackRate) { $rate = [double]$pb.PlaybackRate }
                            $out = @{
                                app = [string]$pick.SourceAppUserModelId
                                title = [string]$p.Title
                                artist = [string]$p.Artist
                                album = [string]$p.AlbumTitle
                                durationMs = [long]($tl.EndTime - $tl.StartTime).TotalMilliseconds
                                positionMs = [long]$tl.Position.TotalMilliseconds
                                updatedMs = [long]$tl.LastUpdatedTime.ToUnixTimeMilliseconds()
                                status = $pb.PlaybackStatus.ToString()
                                rate = $rate
                            } | ConvertTo-Json -Compress
                        }
                    } catch {
                        $out = @{ error = [string]$_ } | ConvertTo-Json -Compress
                    }
                    [Console]::Out.WriteLine($out)
                    [Console]::Out.Flush()
                    Start-Sleep -Milliseconds 1000
                }
                """.formatted(parentPid);
    }
}
