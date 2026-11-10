import{_ as e,d as t,f as n,h as r,nt as i,ot as a,p as o,r as s,rt as c,w as l}from"./useCurrentProject-Biz-75yG.js";import{A as u,D as d,E as f,O as p,T as m,X as ee,bt as te,ct as ne,j as re,u as ie,y as ae}from"./index-BhNX7lpG.js";import{t as oe}from"./search-Cp50lmbb.js";import{t as se}from"./x-C1xbouwa.js";import{C as h,E as ce,S as g,T as _,_ as v,a as y,b,c as x,d as S,f as C,g as le,h as ue,i as w,l as T,m as E,n as D,o as O,p as k,r as de,s as A,t as j,u as M,v as N,w as P,x as fe,y as pe}from"./OrbitControls-B_x557FB.js";import{i as me,n as he,v as ge}from"./ChunkBrowser-B87Tv-5G.js";var F={name:`zoom-in`,size:24,node:[[`circle`,{cx:`11`,cy:`11`,r:`8`,key:`4ej97u`}],[`line`,{x1:`21`,x2:`16.65`,y1:`21`,y2:`16.65`,key:`13gj7c`}],[`line`,{x1:`11`,x2:`11`,y1:`8`,y2:`14`,key:`1vmskp`}],[`line`,{x1:`8`,x2:`14`,y1:`11`,y2:`11`,key:`durymu`}]]};F.node;var _e=o(F),ve=parseInt(`187`.replace(/\D+/g,``)),ye=ve>=125?`uv1`:`uv2`,be=new A,I=new g,L=class extends M{constructor(){super(),this.isLineSegmentsGeometry=!0,this.type=`LineSegmentsGeometry`,this.setIndex([0,2,1,2,3,1,2,4,3,4,5,3,4,6,5,6,7,5]),this.setAttribute(`position`,new T([-1,2,0,1,2,0,-1,1,0,1,1,0,-1,0,0,1,0,0,-1,-1,0,1,-1,0],3)),this.setAttribute(`uv`,new T([-1,2,1,2,-1,1,1,1,-1,-1,1,-1,-1,-2,1,-2],2))}applyMatrix4(e){let t=this.attributes.instanceStart,n=this.attributes.instanceEnd;return t!==void 0&&(t.applyMatrix4(e),n.applyMatrix4(e),t.needsUpdate=!0),this.boundingBox!==null&&this.computeBoundingBox(),this.boundingSphere!==null&&this.computeBoundingSphere(),this}setPositions(e){let t;e instanceof Float32Array?t=e:Array.isArray(e)&&(t=new Float32Array(e));let n=new S(t,6,1);return this.setAttribute(`instanceStart`,new C(n,3,0)),this.setAttribute(`instanceEnd`,new C(n,3,3)),this.computeBoundingBox(),this.computeBoundingSphere(),this}setColors(e,t=3){let n;e instanceof Float32Array?n=e:Array.isArray(e)&&(n=new Float32Array(e));let r=new S(n,t*2,1);return this.setAttribute(`instanceColorStart`,new C(r,t,0)),this.setAttribute(`instanceColorEnd`,new C(r,t,t)),this}fromWireframeGeometry(e){return this.setPositions(e.attributes.position.array),this}fromEdgesGeometry(e){return this.setPositions(e.attributes.position.array),this}fromMesh(e){return this.fromWireframeGeometry(new P(e.geometry)),this}fromLineSegments(e){let t=e.geometry;return this.setPositions(t.attributes.position.array),this}computeBoundingBox(){this.boundingBox===null&&(this.boundingBox=new A);let e=this.attributes.instanceStart,t=this.attributes.instanceEnd;e!==void 0&&t!==void 0&&(this.boundingBox.setFromBufferAttribute(e),be.setFromBufferAttribute(t),this.boundingBox.union(be))}computeBoundingSphere(){this.boundingSphere===null&&(this.boundingSphere=new pe),this.boundingBox===null&&this.computeBoundingBox();let e=this.attributes.instanceStart,t=this.attributes.instanceEnd;if(e!==void 0&&t!==void 0){let n=this.boundingSphere.center;this.boundingBox.getCenter(n);let r=0;for(let i=0,a=e.count;i<a;i++)I.fromBufferAttribute(e,i),r=Math.max(r,n.distanceToSquared(I)),I.fromBufferAttribute(t,i),r=Math.max(r,n.distanceToSquared(I));this.boundingSphere.radius=Math.sqrt(r),isNaN(this.boundingSphere.radius)&&console.error(`THREE.LineSegmentsGeometry.computeBoundingSphere(): Computed radius is NaN. The instanced position data is likely to have NaN values.`,this)}}toJSON(){}applyMatrix(e){return console.warn(`THREE.LineSegmentsGeometry: applyMatrix() has been renamed to applyMatrix4().`),this.applyMatrix4(e)}},xe=class extends L{constructor(){super(),this.isLineGeometry=!0,this.type=`LineGeometry`}setPositions(e){let t=e.length-3,n=new Float32Array(2*t);for(let r=0;r<t;r+=3)n[2*r]=e[r],n[2*r+1]=e[r+1],n[2*r+2]=e[r+2],n[2*r+3]=e[r+3],n[2*r+4]=e[r+4],n[2*r+5]=e[r+5];return super.setPositions(n),this}setColors(e,t=3){let n=e.length-t,r=new Float32Array(2*n);if(t===3)for(let i=0;i<n;i+=t)r[2*i]=e[i],r[2*i+1]=e[i+1],r[2*i+2]=e[i+2],r[2*i+3]=e[i+3],r[2*i+4]=e[i+4],r[2*i+5]=e[i+5];else for(let i=0;i<n;i+=t)r[2*i]=e[i],r[2*i+1]=e[i+1],r[2*i+2]=e[i+2],r[2*i+3]=e[i+3],r[2*i+4]=e[i+4],r[2*i+5]=e[i+5],r[2*i+6]=e[i+6],r[2*i+7]=e[i+7];return super.setColors(r,t),this}fromLine(e){let t=e.geometry;return this.setPositions(t.attributes.position.array),this}},R=class extends N{constructor(e){super({type:`LineMaterial`,uniforms:b.clone(b.merge([O.common,O.fog,{worldUnits:{value:1},linewidth:{value:1},resolution:{value:new fe(1,1)},dashOffset:{value:0},dashScale:{value:1},dashSize:{value:1},gapSize:{value:1}}])),vertexShader:`
				#include <common>
				#include <fog_pars_vertex>
				#include <logdepthbuf_pars_vertex>
				#include <clipping_planes_pars_vertex>

				uniform float linewidth;
				uniform vec2 resolution;

				attribute vec3 instanceStart;
				attribute vec3 instanceEnd;

				#ifdef USE_COLOR
					#ifdef USE_LINE_COLOR_ALPHA
						varying vec4 vLineColor;
						attribute vec4 instanceColorStart;
						attribute vec4 instanceColorEnd;
					#else
						varying vec3 vLineColor;
						attribute vec3 instanceColorStart;
						attribute vec3 instanceColorEnd;
					#endif
				#endif

				#ifdef WORLD_UNITS

					varying vec4 worldPos;
					varying vec3 worldStart;
					varying vec3 worldEnd;

					#ifdef USE_DASH

						varying vec2 vUv;

					#endif

				#else

					varying vec2 vUv;

				#endif

				#ifdef USE_DASH

					uniform float dashScale;
					attribute float instanceDistanceStart;
					attribute float instanceDistanceEnd;
					varying float vLineDistance;

				#endif

				void trimSegment( const in vec4 start, inout vec4 end ) {

					// trim end segment so it terminates between the camera plane and the near plane

					// conservative estimate of the near plane
					float a = projectionMatrix[ 2 ][ 2 ]; // 3nd entry in 3th column
					float b = projectionMatrix[ 3 ][ 2 ]; // 3nd entry in 4th column
					float nearEstimate = - 0.5 * b / a;

					float alpha = ( nearEstimate - start.z ) / ( end.z - start.z );

					end.xyz = mix( start.xyz, end.xyz, alpha );

				}

				void main() {

					#ifdef USE_COLOR

						vLineColor = ( position.y < 0.5 ) ? instanceColorStart : instanceColorEnd;

					#endif

					#ifdef USE_DASH

						vLineDistance = ( position.y < 0.5 ) ? dashScale * instanceDistanceStart : dashScale * instanceDistanceEnd;
						vUv = uv;

					#endif

					float aspect = resolution.x / resolution.y;

					// camera space
					vec4 start = modelViewMatrix * vec4( instanceStart, 1.0 );
					vec4 end = modelViewMatrix * vec4( instanceEnd, 1.0 );

					#ifdef WORLD_UNITS

						worldStart = start.xyz;
						worldEnd = end.xyz;

					#else

						vUv = uv;

					#endif

					// special case for perspective projection, and segments that terminate either in, or behind, the camera plane
					// clearly the gpu firmware has a way of addressing this issue when projecting into ndc space
					// but we need to perform ndc-space calculations in the shader, so we must address this issue directly
					// perhaps there is a more elegant solution -- WestLangley

					bool perspective = ( projectionMatrix[ 2 ][ 3 ] == - 1.0 ); // 4th entry in the 3rd column

					if ( perspective ) {

						if ( start.z < 0.0 && end.z >= 0.0 ) {

							trimSegment( start, end );

						} else if ( end.z < 0.0 && start.z >= 0.0 ) {

							trimSegment( end, start );

						}

					}

					// clip space
					vec4 clipStart = projectionMatrix * start;
					vec4 clipEnd = projectionMatrix * end;

					// ndc space
					vec3 ndcStart = clipStart.xyz / clipStart.w;
					vec3 ndcEnd = clipEnd.xyz / clipEnd.w;

					// direction
					vec2 dir = ndcEnd.xy - ndcStart.xy;

					// account for clip-space aspect ratio
					dir.x *= aspect;
					dir = normalize( dir );

					#ifdef WORLD_UNITS

						// get the offset direction as perpendicular to the view vector
						vec3 worldDir = normalize( end.xyz - start.xyz );
						vec3 offset;
						if ( position.y < 0.5 ) {

							offset = normalize( cross( start.xyz, worldDir ) );

						} else {

							offset = normalize( cross( end.xyz, worldDir ) );

						}

						// sign flip
						if ( position.x < 0.0 ) offset *= - 1.0;

						float forwardOffset = dot( worldDir, vec3( 0.0, 0.0, 1.0 ) );

						// don't extend the line if we're rendering dashes because we
						// won't be rendering the endcaps
						#ifndef USE_DASH

							// extend the line bounds to encompass  endcaps
							start.xyz += - worldDir * linewidth * 0.5;
							end.xyz += worldDir * linewidth * 0.5;

							// shift the position of the quad so it hugs the forward edge of the line
							offset.xy -= dir * forwardOffset;
							offset.z += 0.5;

						#endif

						// endcaps
						if ( position.y > 1.0 || position.y < 0.0 ) {

							offset.xy += dir * 2.0 * forwardOffset;

						}

						// adjust for linewidth
						offset *= linewidth * 0.5;

						// set the world position
						worldPos = ( position.y < 0.5 ) ? start : end;
						worldPos.xyz += offset;

						// project the worldpos
						vec4 clip = projectionMatrix * worldPos;

						// shift the depth of the projected points so the line
						// segments overlap neatly
						vec3 clipPose = ( position.y < 0.5 ) ? ndcStart : ndcEnd;
						clip.z = clipPose.z * clip.w;

					#else

						vec2 offset = vec2( dir.y, - dir.x );
						// undo aspect ratio adjustment
						dir.x /= aspect;
						offset.x /= aspect;

						// sign flip
						if ( position.x < 0.0 ) offset *= - 1.0;

						// endcaps
						if ( position.y < 0.0 ) {

							offset += - dir;

						} else if ( position.y > 1.0 ) {

							offset += dir;

						}

						// adjust for linewidth
						offset *= linewidth;

						// adjust for clip-space to screen-space conversion // maybe resolution should be based on viewport ...
						offset /= resolution.y;

						// select end
						vec4 clip = ( position.y < 0.5 ) ? clipStart : clipEnd;

						// back to clip space
						offset *= clip.w;

						clip.xy += offset;

					#endif

					gl_Position = clip;

					vec4 mvPosition = ( position.y < 0.5 ) ? start : end; // this is an approximation

					#include <logdepthbuf_vertex>
					#include <clipping_planes_vertex>
					#include <fog_vertex>

				}
			`,fragmentShader:`
				uniform vec3 diffuse;
				uniform float opacity;
				uniform float linewidth;

				#ifdef USE_DASH

					uniform float dashOffset;
					uniform float dashSize;
					uniform float gapSize;

				#endif

				varying float vLineDistance;

				#ifdef WORLD_UNITS

					varying vec4 worldPos;
					varying vec3 worldStart;
					varying vec3 worldEnd;

					#ifdef USE_DASH

						varying vec2 vUv;

					#endif

				#else

					varying vec2 vUv;

				#endif

				#include <common>
				#include <fog_pars_fragment>
				#include <logdepthbuf_pars_fragment>
				#include <clipping_planes_pars_fragment>

				#ifdef USE_COLOR
					#ifdef USE_LINE_COLOR_ALPHA
						varying vec4 vLineColor;
					#else
						varying vec3 vLineColor;
					#endif
				#endif

				vec2 closestLineToLine(vec3 p1, vec3 p2, vec3 p3, vec3 p4) {

					float mua;
					float mub;

					vec3 p13 = p1 - p3;
					vec3 p43 = p4 - p3;

					vec3 p21 = p2 - p1;

					float d1343 = dot( p13, p43 );
					float d4321 = dot( p43, p21 );
					float d1321 = dot( p13, p21 );
					float d4343 = dot( p43, p43 );
					float d2121 = dot( p21, p21 );

					float denom = d2121 * d4343 - d4321 * d4321;

					float numer = d1343 * d4321 - d1321 * d4343;

					mua = numer / denom;
					mua = clamp( mua, 0.0, 1.0 );
					mub = ( d1343 + d4321 * ( mua ) ) / d4343;
					mub = clamp( mub, 0.0, 1.0 );

					return vec2( mua, mub );

				}

				void main() {

					#include <clipping_planes_fragment>

					#ifdef USE_DASH

						if ( vUv.y < - 1.0 || vUv.y > 1.0 ) discard; // discard endcaps

						if ( mod( vLineDistance + dashOffset, dashSize + gapSize ) > dashSize ) discard; // todo - FIX

					#endif

					float alpha = opacity;

					#ifdef WORLD_UNITS

						// Find the closest points on the view ray and the line segment
						vec3 rayEnd = normalize( worldPos.xyz ) * 1e5;
						vec3 lineDir = worldEnd - worldStart;
						vec2 params = closestLineToLine( worldStart, worldEnd, vec3( 0.0, 0.0, 0.0 ), rayEnd );

						vec3 p1 = worldStart + lineDir * params.x;
						vec3 p2 = rayEnd * params.y;
						vec3 delta = p1 - p2;
						float len = length( delta );
						float norm = len / linewidth;

						#ifndef USE_DASH

							#ifdef USE_ALPHA_TO_COVERAGE

								float dnorm = fwidth( norm );
								alpha = 1.0 - smoothstep( 0.5 - dnorm, 0.5 + dnorm, norm );

							#else

								if ( norm > 0.5 ) {

									discard;

								}

							#endif

						#endif

					#else

						#ifdef USE_ALPHA_TO_COVERAGE

							// artifacts appear on some hardware if a derivative is taken within a conditional
							float a = vUv.x;
							float b = ( vUv.y > 0.0 ) ? vUv.y - 1.0 : vUv.y + 1.0;
							float len2 = a * a + b * b;
							float dlen = fwidth( len2 );

							if ( abs( vUv.y ) > 1.0 ) {

								alpha = 1.0 - smoothstep( 1.0 - dlen, 1.0 + dlen, len2 );

							}

						#else

							if ( abs( vUv.y ) > 1.0 ) {

								float a = vUv.x;
								float b = ( vUv.y > 0.0 ) ? vUv.y - 1.0 : vUv.y + 1.0;
								float len2 = a * a + b * b;

								if ( len2 > 1.0 ) discard;

							}

						#endif

					#endif

					vec4 diffuseColor = vec4( diffuse, alpha );
					#ifdef USE_COLOR
						#ifdef USE_LINE_COLOR_ALPHA
							diffuseColor *= vLineColor;
						#else
							diffuseColor.rgb *= vLineColor;
						#endif
					#endif

					#include <logdepthbuf_fragment>

					gl_FragColor = diffuseColor;

					#include <tonemapping_fragment>
					#include <${ve>=154?`colorspace_fragment`:`encodings_fragment`}>
					#include <fog_fragment>
					#include <premultiplied_alpha_fragment>

				}
			`,clipping:!0}),this.isLineMaterial=!0,this.onBeforeCompile=function(){this.transparent?this.defines.USE_LINE_COLOR_ALPHA=`1`:delete this.defines.USE_LINE_COLOR_ALPHA},Object.defineProperties(this,{color:{enumerable:!0,get:function(){return this.uniforms.diffuse.value},set:function(e){this.uniforms.diffuse.value=e}},worldUnits:{enumerable:!0,get:function(){return`WORLD_UNITS`in this.defines},set:function(e){e===!0?this.defines.WORLD_UNITS=``:delete this.defines.WORLD_UNITS}},linewidth:{enumerable:!0,get:function(){return this.uniforms.linewidth.value},set:function(e){this.uniforms.linewidth.value=e}},dashed:{enumerable:!0,get:function(){return`USE_DASH`in this.defines},set(e){!!e!=`USE_DASH`in this.defines&&(this.needsUpdate=!0),e===!0?this.defines.USE_DASH=``:delete this.defines.USE_DASH}},dashScale:{enumerable:!0,get:function(){return this.uniforms.dashScale.value},set:function(e){this.uniforms.dashScale.value=e}},dashSize:{enumerable:!0,get:function(){return this.uniforms.dashSize.value},set:function(e){this.uniforms.dashSize.value=e}},dashOffset:{enumerable:!0,get:function(){return this.uniforms.dashOffset.value},set:function(e){this.uniforms.dashOffset.value=e}},gapSize:{enumerable:!0,get:function(){return this.uniforms.gapSize.value},set:function(e){this.uniforms.gapSize.value=e}},opacity:{enumerable:!0,get:function(){return this.uniforms.opacity.value},set:function(e){this.uniforms.opacity.value=e}},resolution:{enumerable:!0,get:function(){return this.uniforms.resolution.value},set:function(e){this.uniforms.resolution.value.copy(e)}},alphaToCoverage:{enumerable:!0,get:function(){return`USE_ALPHA_TO_COVERAGE`in this.defines},set:function(e){!!e!=`USE_ALPHA_TO_COVERAGE`in this.defines&&(this.needsUpdate=!0),e===!0?(this.defines.USE_ALPHA_TO_COVERAGE=``,this.extensions.derivatives=!0):(delete this.defines.USE_ALPHA_TO_COVERAGE,this.extensions.derivatives=!1)}}}),this.setValues(e)}},z=new h,Se=new g,Ce=new g,B=new h,V=new h,H=new h,U=new g,W=new ue,G=new k,we=new g,K=new A,q=new pe,J=new h,Y,X;function Te(e,t,n){return J.set(0,0,-t,1).applyMatrix4(e.projectionMatrix),J.multiplyScalar(1/J.w),J.x=X/n.width,J.y=X/n.height,J.applyMatrix4(e.projectionMatrixInverse),J.multiplyScalar(1/J.w),Math.abs(Math.max(J.x,J.y))}function Ee(e,t){let n=e.matrixWorld,r=e.geometry,i=r.attributes.instanceStart,a=r.attributes.instanceEnd,o=Math.min(r.instanceCount,i.count);for(let r=0,s=o;r<s;r++){G.start.fromBufferAttribute(i,r),G.end.fromBufferAttribute(a,r),G.applyMatrix4(n);let o=new g,s=new g;Y.distanceSqToSegment(G.start,G.end,s,o),s.distanceTo(o)<X*.5&&t.push({point:s,pointOnLine:o,distance:Y.origin.distanceTo(s),object:e,face:null,faceIndex:r,uv:null,[ye]:null})}}function De(e,t,n){let r=t.projectionMatrix,i=e.material.resolution,a=e.matrixWorld,o=e.geometry,s=o.attributes.instanceStart,c=o.attributes.instanceEnd,l=Math.min(o.instanceCount,s.count),u=-t.near;Y.at(1,H),H.w=1,H.applyMatrix4(t.matrixWorldInverse),H.applyMatrix4(r),H.multiplyScalar(1/H.w),H.x*=i.x/2,H.y*=i.y/2,H.z=0,U.copy(H),W.multiplyMatrices(t.matrixWorldInverse,a);for(let t=0,o=l;t<o;t++){if(B.fromBufferAttribute(s,t),V.fromBufferAttribute(c,t),B.w=1,V.w=1,B.applyMatrix4(W),V.applyMatrix4(W),B.z>u&&V.z>u)continue;if(B.z>u){let e=B.z-V.z,t=(B.z-u)/e;B.lerp(V,t)}else if(V.z>u){let e=V.z-B.z,t=(V.z-u)/e;V.lerp(B,t)}B.applyMatrix4(r),V.applyMatrix4(r),B.multiplyScalar(1/B.w),V.multiplyScalar(1/V.w),B.x*=i.x/2,B.y*=i.y/2,V.x*=i.x/2,V.y*=i.y/2,G.start.copy(B),G.start.z=0,G.end.copy(V),G.end.z=0;let o=G.closestPointToPointParameter(U,!0);G.at(o,we);let l=E.lerp(B.z,V.z,o),d=l>=-1&&l<=1,f=U.distanceTo(we)<X*.5;if(d&&f){G.start.fromBufferAttribute(s,t),G.end.fromBufferAttribute(c,t),G.start.applyMatrix4(a),G.end.applyMatrix4(a);let r=new g,i=new g;Y.distanceSqToSegment(G.start,G.end,i,r),n.push({point:i,pointOnLine:r,distance:Y.origin.distanceTo(i),object:e,face:null,faceIndex:t,uv:null,[ye]:null})}}}var Oe=class extends le{constructor(e=new L,t=new R({color:Math.random()*16777215})){super(e,t),this.isLineSegments2=!0,this.type=`LineSegments2`}computeLineDistances(){let e=this.geometry,t=e.attributes.instanceStart,n=e.attributes.instanceEnd,r=new Float32Array(2*t.count);for(let e=0,i=0,a=t.count;e<a;e++,i+=2)Se.fromBufferAttribute(t,e),Ce.fromBufferAttribute(n,e),r[i]=i===0?0:r[i-1],r[i+1]=r[i]+Se.distanceTo(Ce);let i=new S(r,2,1);return e.setAttribute(`instanceDistanceStart`,new C(i,1,0)),e.setAttribute(`instanceDistanceEnd`,new C(i,1,1)),this}raycast(e,t){let n=this.material.worldUnits,r=e.camera;r===null&&!n&&console.error(`LineSegments2: "Raycaster.camera" needs to be set in order to raycast against LineSegments2 while worldUnits is set to false.`);let i=e.params.Line2===void 0?0:e.params.Line2.threshold||0;Y=e.ray;let a=this.matrixWorld,o=this.geometry,s=this.material;X=s.linewidth+i,o.boundingSphere===null&&o.computeBoundingSphere(),q.copy(o.boundingSphere).applyMatrix4(a);let c;if(c=n?X*.5:Te(r,Math.max(r.near,q.distanceToPoint(Y.origin)),s.resolution),q.radius+=c,Y.intersectsSphere(q)===!1)return;o.boundingBox===null&&o.computeBoundingBox(),K.copy(o.boundingBox).applyMatrix4(a);let l;l=n?X*.5:Te(r,Math.max(r.near,K.distanceToPoint(Y.origin)),s.resolution),K.expandByScalar(l),Y.intersectsBox(K)!==!1&&(n?Ee(this,t):De(this,r,t))}onBeforeRender(e){let t=this.material.uniforms;t&&t.resolution&&(e.getViewport(z),this.material.uniforms.resolution.value.set(z.z,z.w))}},ke=class extends Oe{constructor(e=new xe,t=new R({color:Math.random()*16777215})){super(e,t),this.isLine2=!0,this.type=`Line2`}},Z=a(c()),Ae=Z.forwardRef(function({points:e,color:t=16777215,vertexColors:n,linewidth:r,lineWidth:i,segments:a,dashed:o,...s},c){var l;let u=y(e=>e.size),d=Z.useMemo(()=>a?new Oe:new ke,[a]),[f]=Z.useState(()=>new R),p=(n==null||(l=n[0])==null?void 0:l.length)===4?4:3,m=Z.useMemo(()=>{let r=a?new L:new xe,i=e.map(e=>{let t=Array.isArray(e);return e instanceof g||e instanceof h?[e.x,e.y,e.z]:e instanceof fe?[e.x,e.y,0]:t&&e.length===3?[e[0],e[1],e[2]]:t&&e.length===2?[e[0],e[1],0]:e});if(r.setPositions(i.flat()),n){t=16777215;let e=n.map(e=>e instanceof x?e.toArray():e);r.setColors(e.flat(),p)}return r},[e,a,n,p]);return Z.useLayoutEffect(()=>{d.computeLineDistances()},[e,d]),Z.useLayoutEffect(()=>{o?f.defines.USE_DASH=``:delete f.defines.USE_DASH,f.needsUpdate=!0},[o,f]),Z.useEffect(()=>()=>{m.dispose(),f.dispose()},[m]),Z.createElement(`primitive`,_({object:d,ref:c},s),Z.createElement(`primitive`,{object:m,attach:`geometry`}),Z.createElement(`primitive`,_({object:f,attach:`material`,color:t,vertexColors:!!n,resolution:[u.width,u.height],linewidth:r??i??1,dashed:o,transparent:p===4},s)))}),Q=i(),$=6,je=[`#6366f1`,`#10b981`,`#f59e0b`,`#ec4899`,`#0ea5e9`,`#8b5cf6`,`#ef4444`,`#14b8a6`,`#84cc16`,`#f97316`];function Me({points:e,colorOf:t,selected:n,neighbors:r,onSelect:i,dark:a,focusDoc:o=null,linked:s=null}){let[c,l]=(0,Z.useState)(null),u=(0,Z.useMemo)(()=>new Map(e.map((e,t)=>[e.chunkId,t])),[e]),d=(0,Z.useMemo)(()=>Fe(e),[e]),f=e=>new g((e.x-d[0])*$,(e.y-d[1])*$,(e.z-d[2])*$),p=n==null?void 0:e[u.get(n)??-1],m=(0,Z.useMemo)(()=>new Set(r.map(e=>e.chunkId)),[r]);return(0,Q.jsxs)(de,{camera:{position:[0,0,11],fov:50},dpr:[1,2],"aria-label":`向量空間`,children:[(0,Q.jsx)(`color`,{attach:`background`,args:[a?`#09090b`:`#fafafa`]}),(0,Q.jsx)(`ambientLight`,{intensity:1.1}),(0,Q.jsx)(`directionalLight`,{position:[10,10,10],intensity:1.2}),(0,Q.jsx)(Pe,{points:e,colorOf:t,selected:n,neighborSet:m,focusDoc:o,center:d,onHover:l,onSelect:t=>i(e[t].chunkId)}),p&&r.map(t=>{let n=u.get(t.chunkId);return n==null?null:(0,Q.jsx)(Ae,{points:[f(p),f(e[n])],color:a?`#a5b4fc`:`#4f46e5`,lineWidth:1+t.similarity*2.5,transparent:!0,opacity:.25+t.similarity*.7},t.chunkId)}),s&&u.has(s.chunkId)&&(0,Q.jsx)(Ne,{position:f(e[u.get(s.chunkId)])}),c!=null&&e[c]&&(0,Q.jsx)(D,{position:f(e[c]),style:{pointerEvents:`none`},zIndexRange:[10,0],children:(0,Q.jsxs)(`div`,{className:`w-64 -translate-x-1/2 -translate-y-[calc(100%+12px)] rounded-lg border bg-popover px-3 py-2 text-xs text-popover-foreground shadow-lg`,children:[(0,Q.jsx)(`p`,{className:`truncate font-medium`,children:e[c].sourceName}),(0,Q.jsxs)(`p`,{className:`text-muted-foreground`,children:[`p.`,e[c].pageFrom,e[c].heading?`・${e[c].heading}`:``]}),(0,Q.jsx)(`p`,{className:`mt-1 line-clamp-3`,children:e[c].snippet})]})}),(0,Q.jsx)(j,{makeDefault:!0,enableDamping:!0,autoRotate:!n,autoRotateSpeed:.4})]})}function Ne({position:e}){let t=(0,Z.useRef)(null);return w(({clock:e,camera:n})=>{let r=t.current;if(!r)return;r.quaternion.copy(n.quaternion);let i=e.getElapsedTime()%1.6/1.6;r.scale.setScalar(.35+i*.5),r.material.opacity=.9*(1-i)}),(0,Q.jsxs)(`group`,{position:e,children:[(0,Q.jsxs)(`mesh`,{ref:t,children:[(0,Q.jsx)(`ringGeometry`,{args:[.8,1,48]}),(0,Q.jsx)(`meshBasicMaterial`,{color:`#f59e0b`,transparent:!0,depthWrite:!1,side:2})]}),(0,Q.jsxs)(`mesh`,{children:[(0,Q.jsx)(`ringGeometry`,{args:[.32,.4,48]}),(0,Q.jsx)(`meshBasicMaterial`,{color:`#f59e0b`,side:2})]})]})}function Pe({points:e,colorOf:t,selected:n,neighborSet:r,focusDoc:i,center:a,onHover:o,onSelect:s}){let c=(0,Z.useRef)(null),l=(0,Z.useMemo)(()=>new v,[]),u=(0,Z.useRef)(0);return(0,Z.useEffect)(()=>{u.current=0,c.current&&(c.current.boundingSphere=null)},[e]),(0,Z.useEffect)(()=>{let a=c.current;if(!a)return;let o=new x;e.forEach((e,s)=>{o.set(t(e));let c=e.chunkId===n||r.has(e.chunkId);n&&!c?o.lerp(new x(`#888888`),.7):i&&e.documentId!==i&&!c&&o.lerp(new x(`#888888`),.8),a.setColorAt(s,o)}),a.instanceColor&&(a.instanceColor.needsUpdate=!0)},[e,t,n,r,i]),w((t,o)=>{let s=c.current;if(!s)return;u.current=Math.min(1,u.current+o*.8);let d=1-(1-u.current)**3;e.forEach((e,t)=>{let o=i!=null&&e.documentId!==i,c=e.chunkId===n?.28:r.has(e.chunkId)?.18:o?.06:.11;l.position.set((e.x-a[0])*$*d,(e.y-a[1])*$*d,(e.z-a[2])*$*d),l.scale.setScalar(c),l.updateMatrix(),s.setMatrixAt(t,l.matrix)}),s.instanceMatrix.needsUpdate=!0,(u.current<1||s.boundingSphere==null)&&s.computeBoundingSphere()}),(0,Q.jsxs)(`instancedMesh`,{ref:c,args:[void 0,void 0,e.length],onPointerMove:e=>{e.stopPropagation(),o(e.instanceId??null)},onPointerOut:()=>o(null),onClick:e=>{e.stopPropagation(),e.instanceId!=null&&s(e.instanceId)},children:[(0,Q.jsx)(`sphereGeometry`,{args:[1,16,16]}),(0,Q.jsx)(`meshStandardMaterial`,{roughness:.35,metalness:.1})]})}function Fe(e){if(!e.length)return[0,0,0];let t=e=>{let t=[...e].sort((e,t)=>e-t),n=t.length>>1;return t.length%2?t[n]:(t[n-1]+t[n])/2};return[t(e.map(e=>e.x)),t(e.map(e=>e.y)),t(e.map(e=>e.z))]}var Ie={TABLE:`表格`,IMAGE:`圖片`,TEXT:`文字段落`,CHUNK:`引用`,FACTS:`表格數值`};function Le(){let{project:i}=s(),[a,o]=e(),c=a.get(`chunk`),h=a.get(`doc`),[g]=(0,Z.useState)(()=>{let e=a.get(`from`),t=a.get(`chunk`);return e&&t?{chunkId:t,label:`從${Ie[e]??`這裡`}連過來`}:null}),[_,v]=(0,Z.useState)(``),[y,b]=(0,Z.useState)(new Set),x=ce(),[S,C]=(0,Z.useState)(`content`),[le,ue]=Be(),[w,T]=(0,Z.useState)(!1),E=l({queryKey:[`vector-space`,i?.id],queryFn:()=>ae(i.id),enabled:!!i}),D=l({queryKey:[`neighbors`,i?.id,c],queryFn:()=>ie(i.id,c,10),enabled:!!(i&&c)}),O=(0,Z.useMemo)(()=>{let e=new Map;for(let t of E.data?.points??[]){let n=e.get(t.documentId)??{name:t.sourceName,color:je[e.size%je.length],count:0};n.count++,e.set(t.documentId,n)}return e},[E.data]),k=(0,Z.useMemo)(()=>(E.data?.points??[]).filter(e=>!y.has(e.documentId)),[E.data,y]),de=(0,Z.useMemo)(()=>e=>O.get(e.documentId)?.color??`#888`,[O]),A=E.data?.points.find(e=>e.chunkId===c),j=_.trim()?k.filter(e=>`${e.snippet} ${e.heading??``} ${e.sourceName}`.includes(_.trim())).slice(0,8):[],M=(e,t)=>o(n=>{let r=new URLSearchParams(n);return t?r.set(e,t):r.delete(e),r}),N=e=>M(`chunk`,e),P=h?O.get(h):void 0;return(0,Q.jsxs)(`div`,{className:`mx-auto max-w-7xl space-y-4`,children:[(0,Q.jsxs)(`header`,{className:`flex flex-wrap items-center justify-between gap-3`,children:[(0,Q.jsxs)(`div`,{children:[(0,Q.jsx)(`h1`,{className:`text-2xl font-semibold tracking-tight`,children:`向量空間`}),(0,Q.jsx)(`p`,{className:`text-sm text-muted-foreground`,children:`每顆球是一個切塊，位置由語意相近程度決定（UMAP 降到 3 維）；點一顆球看最相近的切塊。拖曳旋轉、滾輪縮放。`})]}),(0,Q.jsx)(ge,{})]}),(0,Q.jsxs)(`div`,{className:`grid gap-4 lg:grid-cols-[minmax(0,1fr)_auto_var(--panel)]`,style:{"--panel":A?`${le}px`:`20rem`},children:[(0,Q.jsxs)(`div`,{className:`relative h-[70vh] min-h-96 overflow-hidden rounded-2xl border bg-card`,children:[E.isPending&&(0,Q.jsx)(t,{className:`size-full`}),E.data&&E.data.points.length===0&&(0,Q.jsx)(`div`,{className:`flex size-full items-center justify-center p-8`,children:(0,Q.jsx)(ne,{icon:(0,Q.jsx)(te,{className:`size-8`}),title:`還沒有向量座標`,children:`切塊建好索引後，背景會自動計算 3D 座標（幾秒到一分鐘）。`})}),E.data&&E.data.points.length>0&&(0,Q.jsx)(Me,{points:k,colorOf:de,selected:c,neighbors:D.data??[],onSelect:N,dark:x,focusDoc:h,linked:g}),(0,Q.jsxs)(`div`,{className:`absolute top-3 left-3 w-72`,children:[(0,Q.jsxs)(`div`,{className:`relative`,children:[(0,Q.jsx)(oe,{className:`absolute top-2.5 left-2.5 size-4 text-muted-foreground`}),(0,Q.jsx)(m,{value:_,onChange:e=>v(e.target.value),placeholder:`搜尋切塊內容…`,className:`bg-background/90 pl-8 backdrop-blur`,"aria-label":`搜尋切塊`})]}),j.length>0&&(0,Q.jsx)(`ul`,{className:`mt-1 max-h-72 overflow-y-auto rounded-lg border bg-popover shadow-lg`,children:j.map(e=>(0,Q.jsx)(`li`,{children:(0,Q.jsxs)(`button`,{type:`button`,onClick:()=>{N(e.chunkId),v(``)},className:`w-full px-3 py-2 text-left text-xs hover:bg-muted`,children:[(0,Q.jsx)(`span`,{className:`line-clamp-2`,children:e.snippet}),(0,Q.jsxs)(`span`,{className:`text-muted-foreground`,children:[e.sourceName,` p.`,e.pageFrom]})]})},e.chunkId))})]}),g&&(0,Q.jsxs)(`button`,{type:`button`,onClick:()=>N(g.chunkId),className:`absolute bottom-3 left-3 flex items-center gap-2 rounded-full bg-amber-500 px-3 py-1 text-xs font-medium text-white shadow`,title:`選取連結過來的切塊`,children:[(0,Q.jsxs)(`span`,{className:`relative flex size-2.5`,children:[(0,Q.jsx)(`span`,{className:`absolute inline-flex size-full animate-ping rounded-full bg-white/80`}),(0,Q.jsx)(`span`,{className:`relative inline-flex size-2.5 rounded-full bg-white`})]}),g.label,`（琥珀色光環）`]}),P&&(0,Q.jsxs)(`div`,{className:`absolute top-3 right-3 flex max-w-72 items-center gap-2 rounded-lg border bg-background/90 px-3 py-1.5 text-xs shadow-sm backdrop-blur`,children:[(0,Q.jsx)(`span`,{className:`size-2.5 shrink-0 rounded-full`,style:{background:P.color}}),(0,Q.jsxs)(`span`,{className:`truncate`,children:[`只看：`,P.name,`（`,P.count,` 塊）`]}),(0,Q.jsx)(`button`,{type:`button`,onClick:()=>M(`doc`,null),className:`shrink-0 text-primary hover:underline`,children:`顯示全部`})]}),E.data?.build?.points!=null&&(0,Q.jsxs)(`p`,{className:`absolute right-3 bottom-3 rounded-md bg-background/80 px-2 py-1 text-xs text-muted-foreground backdrop-blur`,children:[E.data.build.points,` 個切塊`,E.data.build.built_at?`・${new Date(E.data.build.built_at).toLocaleString()}`:``]})]}),A?(0,Q.jsx)(He,{onResize:ue}):(0,Q.jsx)(`span`,{className:`hidden lg:block`}),(0,Q.jsxs)(`aside`,{className:`min-w-0 space-y-4`,children:[A?(0,Q.jsxs)(ee.section,{initial:{opacity:0,x:12},animate:{opacity:1,x:0},className:`flex max-h-[calc(70vh+2rem)] min-h-96 flex-col rounded-2xl border bg-card`,children:[(0,Q.jsxs)(`div`,{className:`flex items-center gap-2 border-b px-4 py-2.5`,children:[(0,Q.jsx)(me,{kind:A.kind}),(0,Q.jsxs)(`p`,{className:`min-w-0 flex-1 truncate text-sm`,title:`${A.sourceName} p.${A.pageFrom}${A.heading?`・${A.heading}`:``}`,children:[(0,Q.jsx)(`span`,{className:`font-medium`,children:A.sourceName}),(0,Q.jsxs)(`span`,{className:`text-muted-foreground`,children:[`・p.`,A.pageFrom,A.heading?`・${A.heading}`:``]})]}),g?.chunkId===A.chunkId&&(0,Q.jsx)(`span`,{className:`shrink-0 rounded-full bg-amber-500/15 px-2 py-0.5 text-[11px] text-amber-700 dark:text-amber-300`,children:g.label}),(0,Q.jsx)(`button`,{type:`button`,onClick:()=>T(!0),"aria-label":`放大檢視`,title:`放大檢視`,className:`rounded p-1 hover:bg-muted`,children:(0,Q.jsx)(_e,{className:`size-4`})}),(0,Q.jsx)(`button`,{type:`button`,onClick:()=>N(null),"aria-label":`取消選取`,className:`rounded p-1 hover:bg-muted`,children:(0,Q.jsx)(se,{className:`size-4`})})]}),(0,Q.jsxs)(`div`,{className:`flex gap-1 border-b px-3`,role:`tablist`,"aria-label":`選取切塊的分頁`,children:[[`content`,`near`].map(e=>(0,Q.jsx)(`button`,{type:`button`,role:`tab`,"aria-selected":S===e,onClick:()=>C(e),className:n(`-mb-px border-b-2 border-transparent px-3 py-2 text-xs text-muted-foreground`,S===e&&`border-primary font-medium text-foreground`),children:e===`content`?`內容`:`最相近（${D.data?.length??`…`}）`},e)),(0,Q.jsx)(r,{to:`/projects/${i?.id}/documents?doc=${A.documentId}`,className:`ml-auto self-center text-xs text-primary hover:underline`,children:`文件的切塊清單 →`})]}),(0,Q.jsx)(`div`,{className:`min-h-0 flex-1 overflow-y-auto p-4`,children:S===`content`?(0,Q.jsx)(`div`,{"aria-label":`切塊內容`,children:(0,Q.jsx)(he,{documentId:A.documentId,chunkId:A.chunkId,fallback:(0,Q.jsx)(`p`,{className:`text-sm`,children:A.snippet})})}):(0,Q.jsxs)(Q.Fragment,{children:[D.isPending&&(0,Q.jsx)(t,{className:`h-32`}),(0,Q.jsx)(`ul`,{className:`space-y-1.5`,"aria-label":`最相近的切塊`,children:D.data?.map((e,t)=>(0,Q.jsx)(ee.li,{initial:{opacity:0,y:4},animate:{opacity:1,y:0},transition:{delay:t*.04},children:(0,Q.jsxs)(`button`,{type:`button`,onClick:()=>N(e.chunkId),className:`w-full rounded-lg p-2 text-left hover:bg-muted`,children:[(0,Q.jsxs)(`div`,{className:`flex items-center gap-1.5 text-xs`,children:[(0,Q.jsx)(`span`,{className:`size-2 shrink-0 rounded-full`,style:{background:O.get(e.documentId)?.color}}),(0,Q.jsx)(`span`,{className:`truncate`,children:e.sourceName}),(0,Q.jsxs)(`span`,{className:`ml-auto shrink-0 tabular-nums text-muted-foreground`,children:[(e.similarity*100).toFixed(0),`%`]})]}),(0,Q.jsx)(`div`,{className:`mt-1 h-1 overflow-hidden rounded-full bg-muted`,children:(0,Q.jsx)(`div`,{className:`h-full bg-primary`,style:{width:`${Math.max(0,e.similarity)*100}%`}})}),(0,Q.jsx)(`p`,{className:`mt-1 line-clamp-2 text-xs text-muted-foreground`,children:e.snippet})]})},e.chunkId))})]})})]},A.chunkId):(0,Q.jsx)(`p`,{className:`rounded-2xl border border-dashed p-4 text-sm text-muted-foreground`,children:`點一顆球，或用左上角搜尋，看它最相近的切塊。`}),(0,Q.jsxs)(`section`,{className:`rounded-2xl border bg-card p-4`,children:[(0,Q.jsx)(`h3`,{className:`mb-2 text-xs font-semibold text-muted-foreground`,children:`文件（點名稱聚焦、點數量隱藏或顯示）`}),(0,Q.jsx)(`ul`,{className:`space-y-1`,children:[...O.entries()].map(([e,t])=>(0,Q.jsxs)(`li`,{className:n(`flex items-center gap-1 rounded text-xs`,h===e&&`bg-primary/10`,y.has(e)&&`opacity-40`),children:[(0,Q.jsxs)(`button`,{type:`button`,onClick:()=>M(`doc`,h===e?null:e),className:`flex min-w-0 flex-1 items-center gap-2 rounded px-1 py-0.5 text-left hover:bg-muted`,title:`聚焦這份文件`,children:[(0,Q.jsx)(`span`,{className:`size-2.5 shrink-0 rounded-full`,style:{background:t.color}}),(0,Q.jsx)(`span`,{className:`truncate`,children:t.name})]}),(0,Q.jsx)(`button`,{type:`button`,onClick:()=>b(t=>{let n=new Set(t);return n.has(e)?n.delete(e):n.add(e),n}),className:`shrink-0 rounded px-1.5 py-0.5 text-muted-foreground hover:bg-muted`,title:y.has(e)?`顯示`:`隱藏`,children:t.count})]},e))})]})]})]}),(0,Q.jsx)(f,{open:w&&!!A,onOpenChange:T,children:(0,Q.jsx)(d,{className:`max-h-[90vh] w-[95vw] max-w-6xl overflow-y-auto sm:max-w-6xl`,children:A&&(0,Q.jsxs)(Q.Fragment,{children:[(0,Q.jsxs)(u,{children:[(0,Q.jsxs)(re,{className:`flex items-center gap-2`,children:[(0,Q.jsx)(me,{kind:A.kind}),A.sourceName]}),(0,Q.jsxs)(p,{children:[`第 `,A.pageFrom,` 頁`,A.heading?`・${A.heading}`:``]})]}),(0,Q.jsx)(he,{documentId:A.documentId,chunkId:A.chunkId,fallback:(0,Q.jsx)(`p`,{className:`text-sm`,children:A.snippet})})]})})})]})}var Re=480,ze=`docrefinery.vectorPanel`;function Be(){let[e,t]=(0,Z.useState)(()=>{let e=null;try{e=Number(localStorage.getItem(ze))||null}catch{}return Ve(e??window.innerWidth*.4)});return[e,e=>{let n=Ve(e);t(n);try{localStorage.setItem(ze,String(Math.round(n)))}catch{}}]}function Ve(e){return Math.max(Re,Math.min(e,window.innerWidth*.7))}function He({onResize:e}){return(0,Q.jsx)(`div`,{role:`separator`,"aria-orientation":`vertical`,"aria-label":`拖曳調整面板寬度`,title:`拖曳調整寬度`,className:`hidden w-1.5 cursor-col-resize rounded-full bg-border transition-colors hover:bg-primary/50 lg:block`,onPointerDown:t=>{let n=t.currentTarget;n.setPointerCapture(t.pointerId);let r=t=>e(window.innerWidth-t.clientX-32),i=()=>{n.removeEventListener(`pointermove`,r),n.removeEventListener(`pointerup`,i)};n.addEventListener(`pointermove`,r),n.addEventListener(`pointerup`,i)}})}export{Le as VectorSpacePage};