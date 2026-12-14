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

// Soft, modern colours: white streets, warm yellow main roads, orange motorways, clear green and
// blue, so a driver can read the road at a glance.
const DAY = {
  name: "Karte Day",
  land: "#F3F1ED",
  residential: "#EEECE7",
  park: "#CFEBC4",
  wood: "#C2E3B5",
  grass: "#D6EECB",
  sand: "#F5ECCD",
  ice: "#EEF4F6",
  pitch: "#D3ECC7",
  cemetery: "#D7E6CF",
  hospital: "#F9E1E1",
  school: "#F2EEDA",
  water: "#9FD0F5",
  waterLabel: "#3F7FB5",
  aeroway: "#E6E4E8",
  runway: "#FFFFFF",
  building: "#E5E2DC",
  buildingOutline: "#D9D5CE",
  building3d: "#E3E0DA",
  minor: "#FFFFFF",
  minorCasing: "#DCD8D1",
  secondary: "#FFFFFF",
  secondaryCasing: "#D2CDC4",
  primary: "#FFE79A",
  primaryCasing: "#EBC461",
  motorway: "#FFC96B",
  motorwayCasing: "#E09C38",
  path: "#FFFFFF",
  rail: "#C6C3BE",
  tunnelOpacity: 0.55,
  boundary: "#A9A4AE",
  roadLabel: "#5B5F66",
  placeLabel: "#30343A",
  minorPlaceLabel: "#585D64",
  poiLabel: "#6A6F76",
  transitLabel: "#2F5F8A",
  halo: "#FFFFFF",
  iconOpacity: 0.9,
  shade: { shadow: "#5E6B5A", highlight: "#FFFFFF", accent: "#7A8574", exaggeration: 0.35 },
};

// Night: deep blue-grey land, roads a little lighter, main roads and motorways in muted amber, so
// the screen stays dark in the car but the road still reads.
const NIGHT = {
  name: "Karte Night",
  land: "#1B2028",
  residential: "#1F252E",
  park: "#1E3329",
  wood: "#1C3026",
  grass: "#1F3329",
  sand: "#2B2A24",
  ice: "#252C35",
  pitch: "#20372B",
  cemetery: "#1F3028",
  hospital: "#33252A",
  school: "#2C2B25",
  water: "#0F2B45",
  waterLabel: "#6E9CC4",
  aeroway: "#252B34",
  runway: "#3A424E",
  building: "#262D36",
  buildingOutline: "#2F3742",
  building3d: "#2A323C",
  minor: "#353D49",
  minorCasing: "#232932",
  secondary: "#414A57",
  secondaryCasing: "#262C35",
  primary: "#6B5C3A",
  primaryCasing: "#3E3624",
  motorway: "#94723D",
  motorwayCasing: "#4F3D20",
  path: "#3A424E",
  rail: "#4A515C",
  tunnelOpacity: 0.5,
  boundary: "#5C6470",
  roadLabel: "#A7AFBA",
  placeLabel: "#DDE2E8",
  minorPlaceLabel: "#B3BAC4",
  poiLabel: "#99A1AC",
  transitLabel: "#8FB3D9",
  halo: "#1B2028",
  iconOpacity: 0.75,
  shade: { shadow: "#05080C", highlight: "#3A4656", accent: "#0B1016", exaggeration: 0.45 },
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
    layers.push(layer);
  }
  addTerrain(style, p.shade, layers);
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
