// Builds Karte's own map styles (day and night) from OpenFreeMap's "Liberty" style.
//
//   node tools/map-style/build-styles.mjs
//
// Liberty is fetched fresh, recoloured with the palettes below and written to
// app/src/main/assets/map/karte-day.json and karte-night.json. The map data, fonts and icons still
// come from OpenFreeMap (free, no key). Liberty: MIT (OpenFreeMap), from OSM Liberty / OSM Bright,
// code BSD 3-Clause, design CC BY 4.0. Map data © OpenStreetMap contributors.
//
// Edit the palettes, run the script, and commit the two JSON files it writes.

import { writeFileSync, mkdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const BASE = "https://tiles.openfreemap.org/styles/liberty";
const OUT = join(dirname(fileURLToPath(import.meta.url)), "../../app/src/main/assets/map");

// Deep Pine (docs/DESIGN.md): one family of quiet pine greys. A bigger road is wider and stronger, not
// another colour, so the convoy's green, amber and red and your blue are the only colours on the map.
// By day a road shows by its outline, at night by its own lightness.
const DAY = {
  name: "Karte Day",
  land: "#EFEFE8",
  residential: "#EBEBE3",
  park: "#D9E2D3",
  wood: "#D0DCCA",
  grass: "#DDE5D7",
  sand: "#ECEADF",
  ice: "#F2F4F1",
  pitch: "#D6E0D0",
  cemetery: "#DBE1D4",
  hospital: "#EDE9E4",
  school: "#ECEBE1",
  water: "#BFD0D2",
  waterLabel: "#3D5A5E",
  aeroway: "#E3E3DC",
  runway: "#FFFFFF",
  building: "#E0E0D7",
  buildingOutline: "#D3D3C9",
  building3d: "#DEDED5",
  minor: "#FFFFFF",
  minorCasing: "#BBBDB1",
  secondary: "#FFFFFF",
  secondaryCasing: "#989C8F",
  primary: "#E1E4D9",
  primaryCasing: "#71786B",
  motorway: "#BEC8BB",
  motorwayCasing: "#465145",
  path: "#FFFFFF",
  rail: "#C9CAC0",
  tunnelOpacity: 0.55,
  boundary: "#A3A79B",
  roadLabel: "#3B4239",
  placeLabel: "#142019",
  minorPlaceLabel: "#4A5249",
  poiLabel: "#565E54",
  transitLabel: "#3D5A5E",
  halo: "#FFFFFF",
  iconOpacity: 0.75,
  shieldOpacity: 1,
  shade: { shadow: "#71786B", highlight: "#FFFFFF", accent: "#8A9184", exaggeration: 0.32 },
};

const NIGHT = {
  name: "Karte Night",
  land: "#111A16",
  residential: "#131D18",
  park: "#16241C",
  wood: "#15231B",
  grass: "#17251D",
  sand: "#1B211B",
  ice: "#1A2420",
  pitch: "#18281F",
  cemetery: "#16231C",
  hospital: "#1A211D",
  school: "#1A211C",
  water: "#081012",
  waterLabel: "#7F9A9C",
  aeroway: "#1B2621",
  runway: "#323E38",
  building: "#1B2621",
  buildingOutline: "#24312B",
  building3d: "#1E2A24",
  minor: "#323E38",
  minorCasing: "#060B09",
  secondary: "#48554E",
  secondaryCasing: "#060B09",
  primary: "#67746C",
  primaryCasing: "#060B09",
  motorway: "#989F90",
  motorwayCasing: "#060B09",
  path: "#2B3630",
  rail: "#2F3B35",
  tunnelOpacity: 0.5,
  boundary: "#4A5750",
  roadLabel: "#B3BDB5",
  placeLabel: "#EFF1E9",
  minorPlaceLabel: "#B3BDB5",
  poiLabel: "#9AA59D",
  transitLabel: "#9DB3B4",
  halo: "#09100D",
  iconOpacity: 0.6,
  shieldOpacity: 0.72, // the signs are white pictures: at full strength they'd outshine the roads
  shade: { shadow: "#000000", highlight: "#48554E", accent: "#000000", exaggeration: 0.5 },
};

// Which road class a Liberty road layer draws, from the middle of its id
// (tunnel_/road_/bridge_ + class + optional _casing).
function roadClass(kind) {
  if (kind.startsWith("motorway")) return "motorway";
  if (kind === "link" || kind === "trunk_primary") return "primary";
  if (kind === "secondary_tertiary") return "secondary";
  if (kind === "minor" || kind === "street" || kind === "service_track") return "minor";
  if (kind.startsWith("path_pedestrian")) return "path";
  if (kind.includes("rail")) return "rail";
  return null;
}

// Hills and valleys, shaded softly under the roads, so mountain and hill roads (what enthusiasts
// drive for) read as such. Elevation from the free public terrain tiles on AWS Open Data (Mapzen's
// Terrarium format, no key); only up to zoom 12 is downloaded, closer in it's stretched.
function addTerrain(style, shade, layers) {
  style.sources.terrain = {
    type: "raster-dem",
    tiles: ["https://elevation-tiles-prod.s3.amazonaws.com/terrarium/{z}/{x}/{y}.png"],
    encoding: "terrarium",
    tileSize: 256,
    maxzoom: 12,
    attribution: "Terrain: Mapzen, AWS Open Data",
  };
  const at = layers.findIndex((l) => l.id.startsWith("waterway_"));
  layers.splice(at, 0, {
    id: "hillshade",
    type: "hillshade",
    source: "terrain",
    paint: {
      "hillshade-shadow-color": shade.shadow,
      "hillshade-highlight-color": shade.highlight,
      "hillshade-accent-color": shade.accent,
      "hillshade-exaggeration": shade.exaggeration,
      "hillshade-illumination-direction": 315,
    },
  });
}

function restyle(base, p) {
  const style = structuredClone(base);
  style.name = p.name;
  delete style.sources.ne2_shaded; // the shaded-relief picture at low zoom looks dated
  const layers = [];
  for (const layer of style.layers) {
    const id = layer.id;
    const paint = (layer.paint ??= {});
    const fill = (c, o) => { paint["fill-color"] = c; if (o !== undefined) paint["fill-opacity"] = o; delete paint["fill-outline-color"]; delete paint["fill-pattern"]; };

    if (id === "natural_earth" || id === "park_outline") continue;
    if (id === "background") paint["background-color"] = p.land;
    else if (id === "park") fill(p.park, 1);
    else if (id === "landuse_residential") fill(p.residential, 1);
    else if (id === "landcover_wood") fill(p.wood, 0.7);
    else if (id === "landcover_grass") fill(p.grass, 0.7);
    else if (id === "landcover_ice") fill(p.ice, 0.8);
    else if (id === "landcover_wetland") fill(p.grass, 0.5);
    else if (id === "landcover_sand") fill(p.sand, 1);
    else if (id === "landuse_pitch" || id === "landuse_track") fill(p.pitch, 1);
    else if (id === "landuse_cemetery") fill(p.cemetery, 1);
    else if (id === "landuse_hospital") fill(p.hospital, 1);
    else if (id === "landuse_school") fill(p.school, 1);
    else if (id === "water") fill(p.water, 1);
    else if (id.startsWith("waterway_") && layer.type === "line") paint["line-color"] = p.water;
    else if (id === "aeroway_fill") fill(p.aeroway, 1);
    else if (id === "aeroway_runway" || id === "aeroway_taxiway") paint["line-color"] = p.runway;
    else if (id === "road_area_pattern") fill(p.path, 0.6);
    else if (id === "building") { paint["fill-color"] = p.building; paint["fill-outline-color"] = p.buildingOutline; }
    else if (id === "building-3d") { paint["fill-extrusion-color"] = p.building3d; paint["fill-extrusion-opacity"] = 0.85; }
    else if (id.startsWith("boundary_")) paint["line-color"] = p.boundary;
    else if (layer.type === "line" && /^(tunnel|road|bridge)_/.test(id)) {
      const m = id.match(/^(tunnel|road|bridge)_(.+?)(_casing)?$/);
      const cls = roadClass(m[2]);
      if (cls) {
        const casing = !!m[3];
        const color = cls === "rail" ? p.rail : casing ? p[`${cls}Casing`] ?? p.minorCasing : p[cls];
        paint["line-color"] = color;
        if (m[1] === "tunnel") paint["line-opacity"] = p.tunnelOpacity;
      }
    }

    if (layer.type === "symbol") {
      const layout = layer.layout ?? {};
      if (layout["text-field"]) {
        let text = null;
        if (id.startsWith("highway-name")) text = p.roadLabel;
        else if (id.startsWith("water") ) text = p.waterLabel;
        else if (id === "poi_transit") text = p.transitLabel;
        else if (id.startsWith("poi_") || id === "airport") text = p.poiLabel;
        else if (id === "label_other" || id === "label_state") text = p.minorPlaceLabel;
        else if (id.startsWith("label_")) text = p.placeLabel;
        if (text) paint["text-color"] = text;
        if (!id.startsWith("highway-shield") && !id.startsWith("road_shield")) {
          paint["text-halo-color"] = p.halo;
          paint["text-halo-width"] = 1.5;
          delete paint["text-halo-blur"];
        }
      }
      if (layout["icon-image"] && (id.startsWith("poi_") || id === "airport")) paint["icon-opacity"] = p.iconOpacity;
    }
    if (/shield/.test(id)) { paint["icon-opacity"] = p.shieldOpacity; paint["text-opacity"] = p.shieldOpacity > 0.9 ? 1 : 0.95; }
    layers.push(layer);
  }
  addTerrain(style, p.shade, layers);
  // Softer sides on the 3D buildings, so the tall ones don't turn dark by day.
  style.light = { anchor: "viewport", color: "#ffffff", intensity: 0.22 };
  style.layers = layers;
  return style;
}

const base = await (await fetch(BASE)).json();
mkdirSync(OUT, { recursive: true });
for (const [file, palette] of [["karte-day.json", DAY], ["karte-night.json", NIGHT]]) {
  const out = restyle(base, palette);
  writeFileSync(join(OUT, file), JSON.stringify(out) + "\n");
  console.log(`${file}: ${out.layers.length} layers`);
}
