/*
 * Bougainvillea Ribbons — animated ribbon-field background.
 * Recreated from the 21st.dev community gradient by @moonshot:
 * https://21st.dev/community/gradients/bougainvillea-ribbons-36d038d5-9b7d-4c11-ac51-e604c1d1f7d4
 *
 * The field is rendered at low resolution and scaled up, matching the source:
 * bands follow `angle`, `wave` bends them across the stripe axis, `softness`
 * feathers the boundaries in OKLab, and an overlay grain pattern sits on top.
 */
(() => {
  'use strict';

  const canvas = document.getElementById('ribbon-field');
  if (!canvas) return;

  const ctx = canvas.getContext('2d');
  if (!ctx) return;

  const PALETTE = [
    { hex: '#C96F4A', pos: 0 },   // Terracotta
    { hex: '#E59866', pos: 22 },  // Clay
    { hex: '#C2185B', pos: 55 },  // Magenta
    { hex: '#8E24AA', pos: 78 },  // Violet
    { hex: '#F8BBD0', pos: 100 }, // Petal
  ];

  const CONFIG = {
    baseAngle: 150,
    softness: 40,
    wave: 38,
    grain: 8,
    speed: 0.4,
    motionAmount: 0.55,
    clockStart: 20.75,
  };

  const STRIPE_FREQUENCY = 2.4;
  const CLOCK_SPEED = 1.2;
  const ANGLE_SWAY = 28;
  const SOFTNESS_SCALE = 0.5;
  const WAVE_SCALE = 0.35;
  const ANIMATED_MAX_EDGE = 288;
  const LUT_SIZE = 8192;

  const stops = [...PALETTE].sort((a, b) => a.pos - b.pos);
  const stopHexes = stops.map((stop) => stop.hex);
  const divs = stops.slice(0, -1).map((stop, index) => (stop.pos + stops[index + 1].pos) / 200);
  const softness = (CONFIG.softness / 100) * SOFTNESS_SCALE;
  const waveAmount = (CONFIG.wave / 100) * WAVE_SCALE;
  const lut = buildLut(stopHexes.map(hexToOklab), divs, softness);

  const grain = ctx.createPattern(buildGrainTile(), 'repeat');
  const lowRes = document.createElement('canvas');
  const lowCtx = lowRes.getContext('2d');
  let pixels = null;

  const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
  let rafId = 0;
  let elapsed = 0;
  let lastTimestamp = null;
  let onScreen = true;

  function hexToRgb(hex) {
    const value = parseInt(hex.slice(1), 16);
    return [(value >> 16) & 255, (value >> 8) & 255, value & 255];
  }

  function srgbToLinear(channel) {
    const c = channel / 255;
    return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
  }

  function hexToOklab(hex) {
    const [r, g, b] = hexToRgb(hex).map(srgbToLinear);
    const l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
    const m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
    const s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
    return [
      0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s,
      1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s,
      0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s,
    ];
  }

  function oklabToRgb(l, a, b) {
    const l_ = Math.pow(l + 0.3963377774 * a + 0.2158037573 * b, 3);
    const m_ = Math.pow(l - 0.1055613458 * a - 0.0638541728 * b, 3);
    const s_ = Math.pow(l - 0.0894841775 * a - 1.291485548 * b, 3);
    return [
      4.0767416621 * l_ - 3.3077115913 * m_ + 0.2309699292 * s_,
      -1.2684380046 * l_ + 2.6097574011 * m_ - 0.3413193965 * s_,
      -0.0041960863 * l_ - 0.7034186147 * m_ + 1.707614701 * s_,
    ].map((channel) => {
      const srgb = channel <= 0.0031308 ? 12.92 * channel : 1.055 * Math.pow(Math.max(0, channel), 1 / 2.4) - 0.055;
      return Math.min(255, Math.max(0, Math.round(255 * srgb)));
    });
  }

  function smoothstep(edge0, edge1, x) {
    if (edge1 <= edge0) return Number(x >= edge1);
    const t = Math.min(1, Math.max(0, (x - edge0) / (edge1 - edge0)));
    return t * t * (3 - 2 * t);
  }

  // The bands are only five stops, so we precompute the blended colours once
  // instead of running the OKLab mix for every pixel on every frame.
  function buildLut(labs, boundaries, feather) {
    const table = new Uint8ClampedArray(LUT_SIZE * 3);
    const divisions = [0, ...boundaries, 1];
    for (let i = 0; i < LUT_SIZE; i++) {
      const position = -0.5 + (i / (LUT_SIZE - 1)) * 2;
      let l = labs[0][0];
      let a = labs[0][1];
      let b = labs[0][2];
      for (let s = 1; s < labs.length; s++) {
        const weight = smoothstep(divisions[s] - feather, divisions[s] + feather, position);
        l += (labs[s][0] - l) * weight;
        a += (labs[s][1] - a) * weight;
        b += (labs[s][2] - b) * weight;
      }
      const rgb = oklabToRgb(l, a, b);
      table[i * 3] = rgb[0];
      table[i * 3 + 1] = rgb[1];
      table[i * 3 + 2] = rgb[2];
    }
    return table;
  }

  function buildGrainTile() {
    const size = 256;
    const tile = document.createElement('canvas');
    tile.width = tile.height = size;
    const tileCtx = tile.getContext('2d');
    const image = tileCtx.createImageData(size, size);
    for (let i = 0; i < image.data.length; i += 4) {
      const value = Math.round(((Math.random() + Math.random()) / 2) * 255);
      image.data[i] = image.data[i + 1] = image.data[i + 2] = value;
      image.data[i + 3] = 255;
    }
    tileCtx.putImageData(image, 0, 0);
    return tile;
  }

  function fillField(width, height, angle, clock) {
    if (!pixels || pixels.width !== width || pixels.height !== height) {
      pixels = new ImageData(width, height);
    }
    const data = pixels.data;
    const radians = (angle / 180) * Math.PI;
    const sin = Math.sin(radians);
    const cos = Math.cos(radians);
    const norm = Math.abs(sin) + Math.abs(cos) || 1;

    for (let row = 0; row < height; row++) {
      const cross = (row + 0.5) / height - 0.5;
      for (let col = 0; col < width; col++) {
        const along = (col + 0.5) / width - 0.5;
        const crossAxis = -along * cos + cross * sin;
        const pos =
          0.5 +
          (along * sin + cross * cos) / norm +
          waveAmount * Math.sin(crossAxis * STRIPE_FREQUENCY * Math.PI * 2 + clock);

        const lutPos = ((Math.min(1.5, Math.max(-0.5, pos)) + 0.5) / 2) * (LUT_SIZE - 1);
        const lower = Math.floor(lutPos);
        const upper = Math.min(LUT_SIZE - 1, lower + 1);
        const mix = lutPos - lower;
        const a = lower * 3;
        const b = upper * 3;
        const out = (row * width + col) * 4;

        data[out] = lut[a] + (lut[b] - lut[a]) * mix;
        data[out + 1] = lut[a + 1] + (lut[b + 1] - lut[a + 1]) * mix;
        data[out + 2] = lut[a + 2] + (lut[b + 2] - lut[a + 2]) * mix;
        data[out + 3] = 255;
      }
    }

    lowCtx.putImageData(pixels, 0, 0);
  }

  function drawFrame(seconds) {
    const width = canvas.width;
    const height = canvas.height;
    if (!width || !height || !lowCtx) return;

    const ph = seconds * CONFIG.speed;
    const angle = CONFIG.baseAngle + Math.sin(ph * 0.6) * ANGLE_SWAY * CONFIG.motionAmount;
    const clock = CONFIG.clockStart + ph * CLOCK_SPEED;

    const scale = Math.min(1, ANIMATED_MAX_EDGE / Math.max(width, height));
    const fieldWidth = Math.max(1, Math.round(width * scale));
    const fieldHeight = Math.max(1, Math.round(height * scale));

    if (lowRes.width !== fieldWidth || lowRes.height !== fieldHeight) {
      lowRes.width = fieldWidth;
      lowRes.height = fieldHeight;
    }

    fillField(fieldWidth, fieldHeight, angle, clock);

    ctx.clearRect(0, 0, width, height);
    ctx.save();
    ctx.imageSmoothingEnabled = true;
    ctx.imageSmoothingQuality = 'high';
    ctx.drawImage(lowRes, 0, 0, width, height);
    ctx.restore();

    if (grain) {
      ctx.save();
      ctx.globalAlpha = Math.max(0.03, (CONFIG.grain / 100) * SOFTNESS_SCALE);
      ctx.globalCompositeOperation = 'overlay';
      ctx.fillStyle = grain;
      ctx.fillRect(0, 0, width, height);
      ctx.restore();
    }
  }

  function resize() {
    const rect = canvas.getBoundingClientRect();
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const width = Math.max(1, Math.round(rect.width * dpr));
    const height = Math.max(1, Math.round(rect.height * dpr));
    if (canvas.width !== width || canvas.height !== height) {
      canvas.width = width;
      canvas.height = height;
      drawFrame(reducedMotion.matches ? 0 : elapsed);
    }
  }

  function tick(timestamp) {
    rafId = 0;
    if (lastTimestamp !== null) elapsed += (timestamp - lastTimestamp) / 1000;
    lastTimestamp = timestamp;
    drawFrame(reducedMotion.matches ? 0 : elapsed);
    if (!reducedMotion.matches && onScreen && !document.hidden) {
      rafId = requestAnimationFrame(tick);
    } else {
      lastTimestamp = null;
    }
  }

  function start() {
    if (!rafId) {
      lastTimestamp = null;
      rafId = requestAnimationFrame(tick);
    }
  }

  function stop() {
    cancelAnimationFrame(rafId);
    rafId = 0;
    lastTimestamp = null;
  }

  if ('ResizeObserver' in window) {
    new ResizeObserver(resize).observe(canvas);
  } else {
    window.addEventListener('resize', resize);
  }

  if ('IntersectionObserver' in window) {
    new IntersectionObserver((entries) => {
      onScreen = entries[0].isIntersecting;
      if (onScreen) start();
      else stop();
    }, { threshold: 0.01 }).observe(canvas);
  }

  document.addEventListener('visibilitychange', () => {
    if (document.hidden) stop();
    else if (onScreen) start();
  });

  reducedMotion.addEventListener('change', () => {
    if (reducedMotion.matches) {
      stop();
      drawFrame(0);
    } else if (onScreen && !document.hidden) {
      start();
    }
  });

  resize();
  start();
})();
