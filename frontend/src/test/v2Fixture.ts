// Reuse the previously audited synthetic teacher fixture. No production records or credentials.
import teacher from '../../../backend/src/test/resources/v2/teacher-draft.json'
import type { V2Row } from '../api/v2ReadonlyApi'
const camel = (row: object): V2Row => Object.fromEntries(Object.entries(row).map(([key,value])=>[key.toLowerCase().replace(/_([a-z])/g,(_,letter:string)=>letter.toUpperCase()),value]))
export const version='TCHR2026_608BA873D2379FB0B04A'
export const detail={...camel(teacher.HC_RULESET[0]),versionCode:version,status:'DRAFT',previewOnly:true,operationallyUsable:false,schedulingReady:false}
const locations=teacher.HC_LOCATION.map(camel)
export const rows:Record<string,V2Row[]>={
  'exam-definitions':teacher.HC_EXAM_DEF.map(camel), locations,
  checkpoints:teacher.HC_CHECKPOINT.map(camel).map(row=>({...row,location:locations.find(location=>location.locationId===row.locationId)??null})),
  offerings:teacher.HC_OFFERING.map(camel), 'exam-rules':teacher.HC_EXAM_RULE.map(camel), 'travel-times':teacher.HC_TRAVEL_TIME.map(camel),
}
export function fixtureResponse(url: string) {
  if(url.includes('?status=')) return new Response(JSON.stringify({items:url.endsWith('DRAFT')?[detail]:[],total:url.endsWith('DRAFT')?1:0}))
  const key=url.split('/').pop()!
  return new Response(JSON.stringify(rows[key]?{items:rows[key],total:rows[key].length,versionCode:version,rulesetStatus:'DRAFT',previewOnly:true}:detail))
}
