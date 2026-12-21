import React from 'react';
export default function Bowl(){
 return <svg viewBox="0 0 260 200" className="bowl" aria-hidden="true">
 <ellipse cx="128" cy="178" rx="93" ry="9" fill="#f5ccaa"/>
 <g fill="none" stroke="#d76232" strokeWidth="4" strokeLinecap="round">
 {[76,105,134].map(x=><path key={x} d={'M'+x+' 55 q-13 -11 0 -22 t0 -22'}/>)}</g>
 <g stroke="#3c2420" strokeWidth="4" strokeLinejoin="round">
 <path fill="#d45326" d="M150 96L225 10q6 -5 9 4l-78 90M162 105l81 -69q8 -3 7 5l-83 70"/>
 <ellipse fill="#fff6db" cx="124" cy="101" rx="97" ry="28"/>
 <path fill="#7caa67" d="M46 102Q29 70 61 80Q68 49 94 76Q114 48 141 76Q171 48 175 78Q212 62 199 106"/>
 <path fill="#ffc04e" d="M58 102Q47 85 72 86Q70 62 97 81Q105 56 126 78Q151 59 153 82Q180 75 190 102"/>
 <path fill="none" d="M76 98q7 -21 22 -4t23 -3t26 2t25 2"/>
 <ellipse fill="#fff8ea" transform="rotate(23 148 81)" cx="148" cy="81" rx="29" ry="23"/>
 <circle fill="#ffa62f" cx="148" cy="81" r="11"/>
 <path fill="#ff683d" d="M27 101Q33 157 92 172L95 179H154L158 172Q211 158 221 101Q122 120 27 101Z"/>
 <path fill="#fff3da" d="M27 99Q123 117 221 99L219 112Q123 131 29 112Z"/>
 <path fill="none" strokeLinecap="round" d="M101 135v6m43 -6v6m-30 5q9 11 18 0"/>
 </g><g fill="#ff6b39"><path d="M27 34l4 13 13 4-13 4-4 13-4-13-13-4 13-4zM232 122l4 12 12 4-12 4-4 12-4-12-12-4 12-4z"/></g></svg>
}
