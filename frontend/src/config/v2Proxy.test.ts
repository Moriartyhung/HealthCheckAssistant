import { expect, it } from 'vitest'
import config from '../../vite.config'

it('selects the V2 proxy first, preserves the full URL, and leaves V1 proxy unchanged',()=>{
  const proxy=config.server!.proxy!
  const match=(url:string)=>Object.entries(proxy).find(([key])=>key.startsWith('^')?new RegExp(key).test(url):url.startsWith(key))
  for(const url of ['/api/v2','/api/v2/rulesets','/api/v2/rulesets?status=DRAFT']) {
    const [,target]=match(url)!
    expect(target).toMatchObject({target:'http://127.0.0.1:8080',changeOrigin:true})
    expect(target).not.toHaveProperty('rewrite')
  }
  expect(match('/api/admin/progress')![0]).toBe('/api')
  expect(match('/api/v20/rulesets')![0]).toBe('/api')
  expect(proxy['/api']).toEqual({target:'http://localhost:8080',changeOrigin:true})
})
