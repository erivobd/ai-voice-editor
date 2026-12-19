import React from "react";
import { AbsoluteFill, Composition, interpolate, useCurrentFrame } from "remotion";

const SmokeTest: React.FC = () => {
  const frame = useCurrentFrame();
  const x = interpolate(frame, [0, 47], [12, 230], { extrapolateRight: "clamp" });
  return (
    <AbsoluteFill style={{ backgroundColor: "#101010", color: "white", justifyContent: "center", alignItems: "center", fontFamily: "Arial" }}>
      <div style={{ fontSize: 24, fontWeight: 700 }}>Next Cut 5-Runner Test</div>
      <div style={{ position: "absolute", left: x, bottom: 32, width: 42, height: 14, borderRadius: 7, background: "#C8FF00" }} />
    </AbsoluteFill>
  );
};

export const RemotionRoot: React.FC = () => (
  <Composition id="Main" component={SmokeTest} durationInFrames={48} fps={24} width={320} height={180} />
);
