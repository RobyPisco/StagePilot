import { time, transpose, type TimeAnchor } from "./domain";

export function Chart({
  body,
  steps = 0,
  cues,
  activeLine,
  recording = false,
  onStampLine,
  onAdjustLine,
}: {
  body: string;
  steps?: number;
  cues?: TimeAnchor[];
  activeLine?: number | null;
  recording?: boolean;
  onStampLine?: (line: number, label: string) => void;
  onAdjustLine?: (line: number, deltaSec: number) => void;
}) {
  const cueMap = new Map<number, TimeAnchor>();
  if (cues) for (const c of cues) cueMap.set(c.line, c);
  return (
    <>
      {body.split("\n").map((line, n) => {
        if (!line.trim()) return <div key={n} style={{ height: 10 }} />;
        const cue = cueMap.get(n);
        const isNow = !recording && activeLine === n;
        const nudgeStyle = {
          marginLeft: 4,
          padding: "1px 6px",
          borderRadius: 5,
          fontSize: 12,
          border: "1px solid var(--sp-border)",
          background: "var(--sp-panel)",
          color: "var(--sp-accent)",
          cursor: "pointer",
          fontWeight: 700,
        } as const;
        const badge = cue ? (
          <span style={{ marginLeft: 10, verticalAlign: "middle", display: "inline-flex", alignItems: "center" }}>
            {recording && onAdjustLine && (
              <button
                type="button"
                aria-label="Anticipa 0.5 secondi"
                style={nudgeStyle}
                onClick={(e) => {
                  e.stopPropagation();
                  onAdjustLine(n, -0.5);
                }}
              >
                −
              </button>
            )}
            <span
              style={{
                marginLeft: recording ? 4 : 0,
                padding: "2px 7px",
                borderRadius: 6,
                fontSize: 12,
                fontFamily: "var(--sp-mono, monospace)",
                fontWeight: 700,
                background: recording || isNow ? "var(--sp-accent)" : "rgba(126,184,255,0.18)",
                color: recording || isNow ? "var(--sp-on)" : "var(--sp-accent)",
              }}
            >
              {time(Math.floor(cue.sec))}
              {recording ? `.${Math.floor(cue.sec * 10) % 10}` : ""}
            </span>
            {recording && onAdjustLine && (
              <button
                type="button"
                aria-label="Ritarda 0.5 secondi"
                style={nudgeStyle}
                onClick={(e) => {
                  e.stopPropagation();
                  onAdjustLine(n, 0.5);
                }}
              >
                +
              </button>
            )}
          </span>
        ) : null;
        if (line.startsWith("#")) {
          const label = line.slice(1).trim();
          return (
            <div
              key={n}
              data-line={n}
              className="sp-chart-section"
              style={
                recording
                  ? {
                      cursor: "pointer",
                      padding: "4px 8px",
                      borderRadius: 8,
                      background: cue ? "rgba(126,184,255,0.14)" : undefined,
                    }
                  : isNow
                    ? {
                        padding: "4px 8px",
                        borderRadius: 8,
                        background: "rgba(126,184,255,0.16)",
                      }
                    : undefined
              }
              onClick={recording ? () => onStampLine?.(n, label) : undefined}
            >
              {label}
              {badge}
            </div>
          );
        }
        const parts: { chord: string; text: string }[] = [];
        let last = 0,
          chord = "";
        for (const match of line.matchAll(/\[([^\]]+)\]/g)) {
          const text = line.slice(last, match.index);
          if (text || chord) parts.push({ chord, text });
          chord = match[1];
          last = (match.index || 0) + match[0].length;
        }
        parts.push({ chord, text: line.slice(last) });
        const label =
          parts
            .map((p) => p.text)
            .join("")
            .trim() ||
          parts
            .map((p) => p.chord)
            .filter(Boolean)
            .join(" ");
        return (
          <div
            className="sp-lyric-line"
            key={n}
            data-line={n}
            style={
              recording
                ? {
                    cursor: "pointer",
                    borderRadius: 6,
                    padding: "2px 6px",
                    background: cue ? "rgba(126,184,255,0.12)" : undefined,
                  }
                : isNow
                  ? {
                      borderRadius: 6,
                      padding: "2px 6px",
                      background: "rgba(126,184,255,0.16)",
                    }
                  : undefined
            }
            onClick={recording ? () => onStampLine?.(n, label) : undefined}
          >
            {parts.map((p, i) => (
              <span className="sp-piece" key={i}>
                <b>{p.chord ? transpose(p.chord, steps) : "\u00a0"}</b>
                {p.text || "\u00a0"}
              </span>
            ))}
            {badge}
          </div>
        );
      })}
    </>
  );
}
