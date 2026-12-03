// Category colors: a validated 8-slot categorical palette, in its fixed order. New categories take the
// next unused slot, so a category keeps its color everywhere and colors are never cycled or repainted.
export const PALETTE = [
  { name: 'Blue', hex: '#2a78d6' },
  { name: 'Orange', hex: '#eb6834' },
  { name: 'Aqua', hex: '#1baf7a' },
  { name: 'Yellow', hex: '#eda100' },
  { name: 'Magenta', hex: '#e87ba4' },
  { name: 'Green', hex: '#008300' },
  { name: 'Violet', hex: '#6250d6' },
  { name: 'Red', hex: '#e34948' },
]

export const UNCATEGORIZED = '#9a9992'

export function nextColor(categories) {
  const used = new Set(categories.map((c) => c.color?.toLowerCase()))
  return (PALETTE.find((p) => !used.has(p.hex)) || PALETTE[categories.length % PALETTE.length]).hex
}

export const colorOf = (c) => c?.color || UNCATEGORIZED

// One-click starter set (same as data/templates/categories_seed.csv)
export const STARTER_CATEGORIES = [
  { name: 'Groceries', examples: ['milk', 'bread', 'bananas', 'eggs'] },
  { name: 'Snacks', examples: ['potato chips', 'chocolate bar', 'cookies'] },
  { name: 'Drinks', examples: ['soda', 'coffee', 'juice'] },
  { name: 'Household', examples: ['paper towels', 'dish soap', 'garbage bags'] },
  { name: 'Personal care', examples: ['toothpaste', 'shampoo', 'body wash'] },
]
