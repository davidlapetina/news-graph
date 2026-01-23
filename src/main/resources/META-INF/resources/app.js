let cy = null;
let allElements = [];
let hiddenTypes = new Set();

const typeColors = {
  'NewsEvent': '#e94560',
  'Company': '#4ecdc4',
  'Government': '#ffe66d',
  'CentralBank': '#ff6b6b',
  'Person': '#f8b500',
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

function getNodeType(types) {
  if (!types) return 'Unknown';
  const typeStr = types.toString();
  for (const type of Object.keys(typeColors)) {
    if (typeStr.includes(type)) return type;
  }
  return 'Unknown';
}

// =========================================================================
// Data Loading
// =========================================================================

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

async function loadTrending() {
  try {
    const response = await fetch('/api/graph/trending?limit=8');
    const data = await response.json();
    const container = document.getElementById('trending-list');
    container.innerHTML = data.map(item => `
      <div class="trending-item" onclick="focusOnEntity('${escapeHtml(item.name)}')">
        <span>${escapeHtml(item.name)}</span>
        <span class="trending-count">${item.mentions || 0}</span>
      </div>
    `).join('');
  } catch (error) {
    console.error('Failed to load trending:', error);
  }
}

async function loadGraph() {
  document.getElementById('loading').style.display = 'block';

  try {
    const response = await fetch('/api/graph/latest');
    const data = await response.json();

    allElements = buildGraphElements(data);
    renderGraph(allElements);
    await Promise.all([loadStats(), loadTrending()]);

  } catch (error) {
    console.error('Failed to load graph:', error);
    document.getElementById('loading').textContent = 'Failed to load graph data. Is the server running?';
  }
}

function buildGraphElements(data) {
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
          type: 'NewsEvent',
          fullLabel: row.news || newsId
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
          type: getNodeType(row.types),
          fullLabel: entityId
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

  return elements;
}

// =========================================================================
// Graph Rendering
// =========================================================================

function renderGraph(elements) {
  document.getElementById('loading').style.display = 'none';

  // Filter out hidden types
  const visibleElements = elements.filter(el => {
    if (el.data.source) return true; // edges
    return !hiddenTypes.has(el.data.type);
  });

  // Also filter edges where source or target is hidden
  const visibleNodeIds = new Set(visibleElements.filter(el => !el.data.source).map(el => el.data.id));
  const filteredElements = visibleElements.filter(el => {
    if (!el.data.source) return true;
    return visibleNodeIds.has(el.data.source) && visibleNodeIds.has(el.data.target);
  });

  if (cy) {
    cy.destroy();
  }

  cy = cytoscape({
    container: document.getElementById('cy'),
    elements: filteredElements,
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
      },
      {
        selector: '.highlighted',
        style: {
          'border-width': 3,
          'border-color': '#4ecdc4'
        }
      },
      {
        selector: '.faded',
        style: {
          'opacity': 0.2
        }
      }
    ]
  });

  // Node click handler - show details
  cy.on('tap', 'node', async function(evt) {
    const node = evt.target;
    const entityName = node.data('id');
    const entityType = node.data('type');

    if (entityType !== 'NewsEvent') {
      await showEntityDetails(entityName, entityType);
    }
  });

  // Background click - close sidebar
  cy.on('tap', function(evt) {
    if (evt.target === cy) {
      closeSidebar();
      cy.elements().removeClass('highlighted faded');
    }
  });
}

// =========================================================================
// Entity Details Sidebar
// =========================================================================

async function showEntityDetails(entityName, entityType) {
  const sidebar = document.getElementById('sidebar');
  sidebar.classList.add('visible');

  document.getElementById('sidebar-title').textContent = entityName;
  document.getElementById('entity-type').textContent = entityType;

  // Highlight the node and its neighbors
  highlightNode(entityName);

  try {
    const response = await fetch(`/api/graph/neighbors/${encodeURIComponent(entityName)}`);
    const data = await response.json();

    // Populate connected entities
    const connectedList = document.getElementById('connected-list');
    const allConnected = [...(data.outgoing || []), ...(data.incoming || [])];
    if (allConnected.length > 0) {
      connectedList.innerHTML = allConnected.slice(0, 10).map(item => `
        <li onclick="focusOnEntity('${escapeHtml(item.name)}')">
          <span>${escapeHtml(item.name)}</span>
          <span class="relation-badge">${item.relation}</span>
        </li>
      `).join('');
    } else {
      connectedList.innerHTML = '<li>No connected entities</li>';
    }

    // Populate related news
    const newsList = document.getElementById('news-list');
    if (data.news && data.news.length > 0) {
      newsList.innerHTML = data.news.map(item => `
        <li>
          <span>${escapeHtml(truncate(item.title, 50))}</span>
        </li>
      `).join('');
    } else {
      newsList.innerHTML = '<li>No related news</li>';
    }

  } catch (error) {
    console.error('Failed to load entity details:', error);
  }
}

function closeSidebar() {
  document.getElementById('sidebar').classList.remove('visible');
  if (cy) {
    cy.elements().removeClass('highlighted faded');
  }
}

function highlightNode(entityName) {
  if (!cy) return;

  cy.elements().removeClass('highlighted faded');
  const node = cy.getElementById(entityName);
  if (node.length > 0) {
    node.addClass('highlighted');
    const neighborhood = node.neighborhood();
    cy.elements().not(neighborhood).not(node).addClass('faded');
    neighborhood.addClass('highlighted');
  }
}

function focusOnEntity(entityName) {
  if (!cy) return;

  const node = cy.getElementById(entityName);
  if (node.length > 0) {
    cy.animate({
      center: { eles: node },
      zoom: 1.5
    }, { duration: 500 });

    showEntityDetails(entityName, node.data('type'));
  }
}

// =========================================================================
// Search & Filter
// =========================================================================

async function applyFilters() {
  const searchQuery = document.getElementById('search-input').value.trim();
  const typeFilter = document.getElementById('type-filter').value;

  if (!searchQuery && !typeFilter) {
    renderGraph(allElements);
    return;
  }

  document.getElementById('loading').style.display = 'block';

  try {
    let url = '/api/graph/search?limit=100';
    if (searchQuery) url += `&q=${encodeURIComponent(searchQuery)}`;
    if (typeFilter) url += `&type=${encodeURIComponent(typeFilter)}`;

    const response = await fetch(url);
    const data = await response.json();

    if (data.length === 0) {
      document.getElementById('loading').textContent = 'No results found';
      setTimeout(() => {
        document.getElementById('loading').style.display = 'none';
      }, 2000);
      return;
    }

    // Build elements from search results
    const elements = data.map(item => ({
      data: {
        id: item.name,
        label: item.name,
        type: getNodeType(item.types),
        fullLabel: item.name
      }
    }));

    renderGraph(elements);

  } catch (error) {
    console.error('Failed to apply filters:', error);
    document.getElementById('loading').style.display = 'none';
  }
}

function clearFilters() {
  document.getElementById('search-input').value = '';
  document.getElementById('type-filter').value = '';
  hiddenTypes.clear();
  updateLegendState();
  renderGraph(allElements);
}

function toggleTypeFilter(type) {
  if (hiddenTypes.has(type)) {
    hiddenTypes.delete(type);
  } else {
    hiddenTypes.add(type);
  }
  updateLegendState();
  renderGraph(allElements);
}

function updateLegendState() {
  document.querySelectorAll('.legend-item').forEach(item => {
    const type = item.dataset.type;
    if (hiddenTypes.has(type)) {
      item.classList.add('inactive');
    } else {
      item.classList.remove('inactive');
    }
  });
}

// =========================================================================
// Actions
// =========================================================================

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
    setTimeout(async () => {
      await loadGraph();
      btn.disabled = false;
      btn.textContent = 'Ingest';
    }, 3000);
  } catch (error) {
    console.error('Failed to trigger ingestion:', error);
    btn.disabled = false;
    btn.textContent = 'Ingest';
  }
}

// =========================================================================
// Utilities
// =========================================================================

function truncate(str, maxLen) {
  if (!str) return '';
  return str.length > maxLen ? str.substring(0, maxLen) + '...' : str;
}

function escapeHtml(str) {
  if (!str) return '';
  return str
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#039;');
}

// =========================================================================
// Keyboard shortcuts
// =========================================================================

document.addEventListener('keydown', (e) => {
  // Escape to close sidebar
  if (e.key === 'Escape') {
    closeSidebar();
  }
  // Enter to apply filters when in search input
  if (e.key === 'Enter' && document.activeElement.id === 'search-input') {
    applyFilters();
  }
});

// =========================================================================
// Initialize
// =========================================================================

document.addEventListener('DOMContentLoaded', loadGraph);
