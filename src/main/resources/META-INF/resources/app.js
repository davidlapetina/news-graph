let cy = null;

const typeColors = {
  'NewsEvent': '#e94560',
  'Company': '#4ecdc4',
  'Government': '#ffe66d',
  'CentralBank': '#ff6b6b',
  'Region': '#95e1d3',
  'Sector': '#a8d8ea',
  'Indicator': '#dfe6e9'
};

function getNodeColor(types) {
  if (!types) return '#888';
  const typeStr = types.toString();
  for (const [type, color] of Object.entries(typeColors)) {
    if (typeStr.includes(type)) return color;
  }
  return '#888';
}

async function loadStats() {
  try {
    const response = await fetch('/api/graph/stats');
    const stats = await response.json();
    document.getElementById('news-count').textContent = stats.newsEvents || 0;
    document.getElementById('entity-count').textContent = stats.entities || 0;
    document.getElementById('relation-count').textContent = stats.relations || 0;
  } catch (error) {
    console.error('Failed to load stats:', error);
  }
}

async function loadGraph() {
  document.getElementById('loading').style.display = 'block';

  try {
    const response = await fetch('/api/graph/latest');
    const data = await response.json();

    const elements = [];
    const nodeIds = new Set();

    data.forEach(row => {
      const newsId = row.newsId || row.news;
      const entityId = row.entity;

      // Add news node if not already added
      if (newsId && !nodeIds.has(newsId)) {
        elements.push({
          data: {
            id: newsId,
            label: truncate(row.news || newsId, 40),
            type: 'NewsEvent'
          }
        });
        nodeIds.add(newsId);
      }

      // Add entity node if not already added
      if (entityId && !nodeIds.has(entityId)) {
        elements.push({
          data: {
            id: entityId,
            label: entityId,
            type: row.types || 'Entity'
          }
        });
        nodeIds.add(entityId);
      }

      // Add edge
      if (newsId && entityId) {
        const edgeId = newsId + '_' + entityId;
        elements.push({
          data: {
            id: edgeId,
            source: newsId,
            target: entityId,
            relation: row.relation || 'MENTIONS'
          }
        });
      }
    });

    renderGraph(elements);
    await loadStats();

  } catch (error) {
    console.error('Failed to load graph:', error);
    document.getElementById('loading').textContent = 'Failed to load graph data. Is the server running?';
  }
}

function truncate(str, maxLen) {
  if (!str) return '';
  return str.length > maxLen ? str.substring(0, maxLen) + '...' : str;
}

function renderGraph(elements) {
  document.getElementById('loading').style.display = 'none';

  if (cy) {
    cy.destroy();
  }

  cy = cytoscape({
    container: document.getElementById('cy'),
    elements: elements,
    layout: {
      name: 'cose',
      animate: true,
      animationDuration: 500,
      nodeRepulsion: 8000,
      idealEdgeLength: 100,
      gravity: 0.25
    },
    style: [
      {
        selector: 'node',
        style: {
          'label': 'data(label)',
          'text-valign': 'bottom',
          'text-halign': 'center',
          'font-size': '10px',
          'color': '#fff',
          'text-outline-color': '#1a1a2e',
          'text-outline-width': 2,
          'background-color': function(ele) {
            return getNodeColor(ele.data('type'));
          },
          'width': function(ele) {
            return ele.data('type') === 'NewsEvent' ? 30 : 20;
          },
          'height': function(ele) {
            return ele.data('type') === 'NewsEvent' ? 30 : 20;
          }
        }
      },
      {
        selector: 'edge',
        style: {
          'width': 2,
          'line-color': '#555',
          'target-arrow-color': '#555',
          'target-arrow-shape': 'triangle',
          'curve-style': 'bezier',
          'opacity': 0.7
        }
      },
      {
        selector: 'node:selected',
        style: {
          'border-width': 3,
          'border-color': '#fff'
        }
      },
      {
        selector: 'edge:selected',
        style: {
          'line-color': '#e94560',
          'target-arrow-color': '#e94560',
          'width': 3
        }
      }
    ]
  });

  // Add click handler for nodes
  cy.on('tap', 'node', function(evt) {
    const node = evt.target;
    console.log('Selected node:', node.data());
  });
}

async function refreshData() {
  const btn = document.getElementById('refresh-btn');
  btn.disabled = true;
  btn.textContent = 'Loading...';

  await loadGraph();

  btn.disabled = false;
  btn.textContent = 'Refresh';
}

async function triggerIngest() {
  const btn = document.getElementById('ingest-btn');
  btn.disabled = true;
  btn.textContent = 'Ingesting...';

  try {
    await fetch('/api/graph/refresh', { method: 'POST' });
    // Wait a moment then refresh the view
    setTimeout(async () => {
      await loadGraph();
      btn.disabled = false;
      btn.textContent = 'Trigger Ingestion';
    }, 2000);
  } catch (error) {
    console.error('Failed to trigger ingestion:', error);
    btn.disabled = false;
    btn.textContent = 'Trigger Ingestion';
  }
}

// Load graph on page load
document.addEventListener('DOMContentLoaded', loadGraph);
