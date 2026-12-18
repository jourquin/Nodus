document.title = project.name + " — Nodus";
const map = new L.Map("map", {zoomSnap: 0, maxZoom: 22});
map.getContainer().style.background = project.background;
const bounds = new L.LatLngBounds(project.bounds);
if (bounds.isValid() && project.bounds[0][1] < project.bounds[1][1]
    && project.bounds[0][0] < project.bounds[1][0]) {
  map.fitBounds(bounds);
} else {
  map.setView(project.center, 2);
}
new L.ScaleControl({imperial: false}).addTo(map);

const panel = document.createElement("details");
panel.id = "layer-panel";
panel.open = true;
const summary = document.createElement("summary");
summary.textContent = project.layersLabel;
panel.append(summary);
document.body.append(panel);

function checkbox(name, visible, change) {
  const label = document.createElement("label");
  const input = document.createElement("input");
  input.type = "checkbox";
  input.checked = visible;
  input.addEventListener("change", () => change(input.checked));
  label.append(input, document.createTextNode(name));
  panel.append(label);
}

function popup(feature, name) {
  const container = document.createElement("div");
  container.className = "nodus-popup";
  const title = document.createElement("strong");
  title.textContent = name;
  container.append(title);
  const table = document.createElement("table");
  for (const [field, value] of Object.entries(feature.properties)) {
    const row = table.insertRow();
    const key = document.createElement("th");
    key.textContent = field;
    row.append(key);
    row.insertCell().textContent = value == null ? "" : String(value);
  }
  container.append(table);
  return container;
}

function pointMarker(feature, latlng, pane, renderer) {
  const style = feature.style;
  if (style.oval) {
    return new L.CircleMarker(latlng, {...style, pane, renderer});
  }
  const square = document.createElement("div");
  square.style.cssText = "box-sizing:border-box;width:100%;height:100%;";
  square.style.backgroundColor = style.fillColor
      + Math.round(style.fillOpacity * 255).toString(16).padStart(2, "0");
  square.style.border = style.weight + "px solid " + style.color
      + Math.round(style.opacity * 255).toString(16).padStart(2, "0");
  const size = style.radius * 2 + style.weight;
  return new L.Marker(latlng, {pane, icon: new L.DivIcon({
    className: "nodus-square", html: square, iconSize: [size, size]
  })});
}

function vectorLayer(definition, pane) {
  const renderer = new L.Canvas({pane, padding: 0.5});
  // Draw solid casings first, below the corresponding patterned strokes.
  const casings = definition.data.features.filter(feature =>
    feature.style.casing && feature.geometry.type.includes("Line"));
  const outer = new L.GeoJSON(casings, {
    pane, renderer, interactive: false,
    style: feature => ({
      color: feature.style.casing,
      opacity: feature.style.casingOpacity,
      weight: feature.style.weight + 2,
      interactive: false
    })
  });
  const vectors = new L.GeoJSON(definition.data, {
    pane, renderer,
    style: feature => ({...feature.style, pane, renderer}),
    pointToLayer: (feature, latlng) => pointMarker(feature, latlng, pane, renderer),
    onEachFeature: (feature, layer) => {
      layer.bindPopup(() => popup(feature, definition.name));
      if (feature.label) {
        const label = document.createElement("span");
        label.textContent = feature.label;
        label.style.color = feature.labelColor;
        label.style.fontSize = feature.labelSize + "px";
        layer.bindTooltip(label, {
          permanent: true, direction: "right", className: "nodus-label"
        });
      }
    }
  });
  return new L.LayerGroup([outer, vectors]);
}

// Nodus orders its layers from foreground to background. Dedicated panes preserve
// that order even when a user toggles a layer off and on.
layers.forEach((definition, index) => {
  const pane = "nodus-" + index;
  map.createPane(pane).style.zIndex = String(200 + layers.length - index);
  let layer;
  if (definition.tiles) {
    const attribution = definition.tiles.includes("openstreetmap.org")
      ? '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
      : definition.name.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
    layer = new L.TileLayer(definition.tiles, {pane, attribution, maxZoom: 22});
  } else if (definition.wms) {
    layer = new L.WMSTileLayer(definition.wms, {
      pane, layers: definition.layers, styles: definition.styles,
      format: definition.format, transparent: true, crs: L.EPSG4326, maxZoom: 22
    });
  } else {
    layer = vectorLayer(definition, pane);
  }
  if (definition.visible) {
    layer.addTo(map);
  }
  checkbox(definition.name, definition.visible, visible => {
    if (visible) {
      layer.addTo(map);
    } else {
      map.removeLayer(layer);
    }
  });
});

if (project.decoration) {
  const decoration = document.getElementById("decoration");
  decoration.src = project.decoration;
  decoration.hidden = false;
  checkbox(project.decorationLabel, true, visible => {
    decoration.hidden = !visible;
  });
}
