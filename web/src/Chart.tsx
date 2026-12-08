import { time, transpose, type TimeAnchor } from "./domain";

export function Chart({
  body,
  steps = 0,
  cues,
  recording = false,
  onStampLine,
}: {
  body: string;
  steps?: number;
  cues?: TimeAnchor[];
  recording?: boolean;
  onStampLine?: (line: number, label: string) => void;
}) {
  const cueMap = new Map<number, TimeAnchor>();
  if (cues) for (const c of cues) cueMap.set(c.line, c);
  return (
    <>
      {body.split("\n").map((line, n) => {
        if (!line.trim()) return <div key={n} style={{ height: 10 }} />;
        const cue = cueMap.get(n);
        const badge = cue ? (
          <span
            style={{
              marginLeft: 10,
              padding: "2px 7px",
              borderRadius: 6,
              fontSize: 12,
              fontFamily: "var(--sp-mono, monospace)",
              fontWeight: 700,
              background: recording ? "var(--sp-accent)" : "rgba(126,184,255,0.18)",
              color: recording ? "var(--sp-on)" : "var(--sp-accent)",
              verticalAlign: "middle",
            }}
          >
            {time(Math.floor(cue.sec))}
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
