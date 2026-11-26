import * as THREE from 'three'
// No objects, transforms, geometry, opacity, visibility, camera, clocks,
// text, canvas calls, texture contents or animation functions are changed.
const COLOR = `
  vec3 yinlingPalette(vec3 source) {
    float luma = dot(source, vec3(0.2126, 0.7152, 0.0722));
    float green = smoothstep(0.012, 0.07, source.g - source.r) * smoothstep(0.006, 0.055, source.g - source.b);
    vec3 blue = vec3(0.13, 0.39, 0.63);
    blue *= luma / max(dot(blue, vec3(0.2126, 0.7152, 0.0722)), 0.001);
    vec3 color = mix(source, blue, green * 0.82);
    float warmth = smoothstep(0.025, 0.14, source.r - source.b) * smoothstep(0.0, 0.08, source.g - source.b);
    vec3 gold = vec3(0.74, 0.57, 0.30);
    gold *= luma / max(dot(gold, vec3(0.2126, 0.7152, 0.0722)), 0.001);
    color = mix(color, gold, warmth * 0.35);
    float neutral = 1.0 - smoothstep(0.06, 0.20, max(source.r, max(source.g, source.b)) - min(source.r, min(source.g, source.b)));
    color = mix(color, color * vec3(0.96, 0.993, 1.015), neutral * 0.64);
    return max(color, vec3(0.0));
  }
`
// Reuse v19 camera parallax and chapter weights, with no new motion clock.
const AURORA = `
  float yinlingPool(vec2 point, vec2 center, vec2 spread) {
    vec2 relative = (point - center) / spread;
    return exp(-dot(relative, relative) * 2.0);
  }
  vec3 yinlingAurora(vec2 uv) {
    vec2 p = uv + sceneryParallax * vec2(0.58, 0.45);
    vec3 color = vec3(0.008, 0.023, 0.042);
    color += vec3(0.022, 0.090, 0.171) * yinlingPool(p, vec2(0.44, 0.61), vec2(0.53, 0.53));
    color += vec3(0.012, 0.124, 0.181) * yinlingPool(p, vec2(0.70, 0.38), vec2(0.35, 0.38));
    color += vec3(0.020, 0.052, 0.113) * yinlingPool(p, vec2(0.26, 0.25), vec2(0.34, 0.31));
    color += vec3(0.026, 0.017, 0.007) * yinlingPool(p, vec2(0.81, 0.76), vec2(0.36, 0.34));
    float reading = sceneryWeights[2] + sceneryWeights[4] + sceneryWeights[5];
    color *= 1.0 - reading * 0.08;
    float vignette = 1.0 - 0.28 * smoothstep(0.20, 0.86, length((uv - 0.5) * vec2(1.35, 1.0)));
    float lower = smoothstep(0.04, 0.36, uv.y);
    return color * vignette * mix(0.64, 1.0, lower);
  }
`
function shadeMaterial(material, uniform, glass) {
  const original = material.onBeforeCompile, originalKey = material.customProgramCacheKey()
  material.onBeforeCompile = function(shader, renderer) {
    original.call(this, shader, renderer)
    shader.uniforms.yinlingStyle = uniform
    shader.fragmentShader = 'uniform float yinlingStyle;\n' + COLOR + shader.fragmentShader
    const marker = '#include <opaque_fragment>'
    if (!shader.fragmentShader.includes(marker)) throw new Error('Unsupported style material: ' + material.type)
    const surface = glass ? `
      #ifdef USE_MAP
        float baseLight = dot(outgoingLight, vec3(0.2126, 0.7152, 0.0722));
        float chroma = max(outgoingLight.r, max(outgoingLight.g, outgoingLight.b)) - min(outgoingLight.r, min(outgoingLight.g, outgoingLight.b));
        float porcelain = smoothstep(0.50, 0.88, baseLight) * (1.0 - smoothstep(0.07, 0.24, chroma));
        vec2 sheetUv = vMapUv;
        float rim = exp(-min(min(sheetUv.x, 1.0 - sheetUv.x), min(sheetUv.y, 1.0 - sheetUv.y)) * 140.0);
        float sheen = pow(clamp(1.0 - length((sheetUv - vec2(0.13, 0.91)) * vec2(0.8, 0.9)), 0.0, 1.0), 4.0);
        vec3 ice = styled * vec3(0.91, 0.965, 1.0);
        styled = mix(styled, ice, porcelain * 0.72);
        styled += (vec3(0.09, 0.13, 0.17) * rim + vec3(0.012, 0.020, 0.027) * sheen) * porcelain;
      #endif
    ` : ''
    shader.fragmentShader = shader.fragmentShader.replace(marker, `
      vec3 styled = yinlingPalette(outgoingLight);
      ${surface}
      outgoingLight = mix(outgoingLight, styled, yinlingStyle);
      ${marker}
    `)
  }
  material.customProgramCacheKey = () => originalKey + '|v19-style-only-blue-gold-glass|' + (glass ? 'sheet' : 'solid')
  material.needsUpdate = true
}
export function installStyle(stage) {
  const uniform = { value: 1 }, materialSet = new Set(), deviceMaterials = new Set(), surfaces = new Set()
  stage.scene.traverse(object => {
    if (object.userData.screenMat) deviceMaterials.add(object.userData.screenMat)
    if (object.material?.isMeshBasicMaterial && object.material.map && (object.userData.width && object.userData.height || object.parent?.name.startsWith('source-page-'))) surfaces.add(object.material)
  })
  for (const root of [stage.scene, stage.overlay]) root.traverse(object => {
    for (const material of Array.isArray(object.material) ? object.material : object.material ? [object.material] : []) materialSet.add(material)
  })
  let styled = 0
  const physical = []
  for (const material of materialSet) {
    if (material.isShaderMaterial || deviceMaterials.has(material)) continue
    if (material.map?.image instanceof HTMLImageElement) continue
    if (!(material.isMeshBasicMaterial || material.isMeshStandardMaterial || material.isLineBasicMaterial || material.isPointsMaterial)) continue
    shadeMaterial(material, uniform, surfaces.has(material)); styled++
    if (material.isMeshPhysicalMaterial) physical.push({ material, roughness: material.roughness, clearcoat: material.clearcoat, clearcoatRoughness: material.clearcoatRoughness })
  }
  const background = stage.studio.background.material, originalBackground = background.fragmentShader
  background.uniforms.yinlingStyle = uniform
  background.fragmentShader = '#define main v19SceneryMain\n' + originalBackground + '\n#undef main\nuniform float yinlingStyle;\n' + AURORA + `
    void main() {
      if (yinlingStyle < 0.5) { v19SceneryMain(); return; }
      vec2 uv = gl_FragCoord.xy / sceneryResolution;
      gl_FragColor = vec4(yinlingAurora(uv), 1.0);
    }
  `
  background.needsUpdate = true
  const originalRender = stage.render, directional = stage.scene.children.filter(object => object.isDirectionalLight)
  const restore = () => {
    for (const entry of physical) { entry.material.roughness = entry.roughness; entry.material.clearcoat = entry.clearcoat; entry.material.clearcoatRoughness = entry.clearcoatRoughness }
  }
  stage.render = function() {
    if (uniform.value) {
      if (directional[0]) directional[0].color.setHex(0xe5eff6)
      if (directional[1]) directional[1].color.setHex(0x90bada)
      stage.scene.fog.color.setHex(0x10283d)
      stage.bloom.strength = 0.24; stage.bloom.radius = 0.64
      for (const entry of physical) { entry.material.roughness = Math.min(entry.roughness, 0.23); entry.material.clearcoat = Math.max(entry.clearcoat, 0.46); entry.material.clearcoatRoughness = Math.min(entry.clearcoatRoughness, 0.13) }
    } else restore()
    return originalRender.call(this)
  }
  return { name: 'v19 原动画 · PPT 蓝金玻璃', modifiedMaterials: styled, preservesAnimationFunctions: true, setEnabled(value) { uniform.value = value ? 1 : 0; if (!value) restore() } }
}
